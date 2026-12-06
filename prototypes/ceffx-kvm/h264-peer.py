"""Throwaway loopback sender, with a moving synthetic frame and H.264 only."""
import asyncio
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from threading import Thread

from aiortc import RTCConfiguration, RTCPeerConnection, RTCRtpSender, RTCSessionDescription, VideoStreamTrack

PAGE = b'''<!doctype html><meta charset="utf-8"><title>CEFFX H.264 fixture</title>
<video autoplay muted></video><script>
(async () => {
    const peer = new RTCPeerConnection({iceServers: []});
    const receiving = peer.addTransceiver('video', {direction: 'recvonly'});
    receiving.setCodecPreferences(RTCRtpReceiver.getCapabilities('video').codecs
        .filter(codec => codec.mimeType.toLowerCase() === 'video/h264'));
    peer.ontrack = event => document.querySelector('video').srcObject = new MediaStream([event.track]);
    await peer.setLocalDescription(await peer.createOffer());
    await new Promise(resolve => {
        if (peer.iceGatheringState === 'complete') resolve();
        else peer.addEventListener('icegatheringstatechange', () => {
            if (peer.iceGatheringState === 'complete') resolve();
        });
    });
    const response = await fetch('/offer', {method: 'POST', body: JSON.stringify(peer.localDescription)});
    await peer.setRemoteDescription(await response.json());
})();
</script>'''

class MovingPattern(VideoStreamTrack):
    async def recv(self):
        frame = await super().recv()
        light = 80 if (frame.pts // 30_000) % 2 else 175
        plane = frame.planes[0]
        plane.update(bytes([light]) * plane.buffer_size)
        return frame

loop = asyncio.new_event_loop()
Thread(target=loop.run_forever, daemon=True).start()
peers = []

async def respond(body):
    offer = RTCSessionDescription(**body)
    peer = RTCPeerConnection(RTCConfiguration(iceServers=[]))
    peers.append(peer)
    transceiver = peer.addTransceiver(MovingPattern(), direction='sendonly')
    transceiver.setCodecPreferences([codec for codec in RTCRtpSender.getCapabilities('video').codecs
                                     if codec.mimeType.lower() == 'video/h264'])
    await peer.setRemoteDescription(offer)
    await peer.setLocalDescription(await peer.createAnswer())
    return json.dumps({'type': peer.localDescription.type, 'sdp': peer.localDescription.sdp}).encode()

class Server(BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200)
        self.send_header('Content-Type', 'text/html;charset=utf-8')
        self.end_headers()
        self.wfile.write(PAGE)

    def do_POST(self):
        size = int(self.headers['Content-Length'])
        body = json.loads(self.rfile.read(size))
        answer = asyncio.run_coroutine_threadsafe(respond(body), loop).result(timeout=10)
        self.send_response(200)
        self.send_header('Content-Type', 'application/json')
        self.end_headers()
        self.wfile.write(answer)

if __name__ == '__main__':
    ThreadingHTTPServer(('127.0.0.1', 19232), Server).serve_forever()
