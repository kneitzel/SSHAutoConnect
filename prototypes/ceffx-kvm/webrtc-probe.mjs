// Throwaway CDP observation. Retain only codec and frame counts, never console pixels or device credentials.
const port = process.argv[2];
const endpoint = process.argv[3];
const base = `http://127.0.0.1:${port}`;
const targets = await (await fetch(`${base}/json/list`)).json();
const target = targets.find(entry => entry.type === 'page');
if (!target) throw new Error('CEF did not expose a page');
const socket = new WebSocket(target.webSocketDebuggerUrl);
await new Promise((resolve, reject) => {
    socket.onopen = resolve;
    socket.onerror = reject;
});
let id = 0;
const calls = new Map();
socket.onmessage = event => {
    const message = JSON.parse(event.data);
    if (!calls.has(message.id)) return;
    const {resolve, reject} = calls.get(message.id);
    calls.delete(message.id);
    if (message.error) reject(message.error);
    else resolve(message.result);
};
function call(method, params = {}) {
    return new Promise((resolve, reject) => {
        const token = ++id;
        calls.set(token, {resolve, reject});
        socket.send(JSON.stringify({id: token, method, params}));
    });
}
async function snapshot() {
    const {result} = await call('Runtime.evaluate', {
        expression: `(async () => ({
            remoteDescription: openedPeers.map(peer => Boolean(peer.remoteDescription)),
            states: openedPeers.map(peer => peer.connectionState),
            loginForm: Boolean(document.querySelector('input[type="password"]')),
            h264Capability: RTCRtpReceiver.getCapabilities("video")?.codecs
                .some(codec => codec.mimeType.toLowerCase() === "video/h264"),
            frames: (await Promise.all(openedPeers.map(async peer => {
                const stats = await peer.getStats();
                return Array.from(stats.values()).filter(stat => stat.type === 'inbound-rtp' && stat.kind === 'video')
                    .map(stat => ({codec: stats.get(stat.codecId)?.mimeType, decoded: stat.framesDecoded,
                        received: stat.framesReceived}));
            }))).flat(),
        }))()`, returnByValue: true, awaitPromise: true,
    });
    return result.value;
}
try {
    await call('Page.enable');
    await call('Page.addScriptToEvaluateOnNewDocument', {source: `
        window.openedPeers = [];
        if (window.RTCPeerConnection) {
            window.RTCPeerConnection = new Proxy(window.RTCPeerConnection, {
                construct(target, args, newTarget) {
                    const peer = Reflect.construct(target, args, newTarget);
                    openedPeers.push(peer);
                    return peer;
                }
            });
        }
    `});
    await call('Page.navigate', {url: endpoint});
    for (let i = 0; i < 10; i++) {
        await new Promise(resolve => setTimeout(resolve, 1200));
        console.log(JSON.stringify(await snapshot()));
    }
} finally {
    socket.close();
}
