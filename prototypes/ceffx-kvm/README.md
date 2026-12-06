# Throwaway CEFFX WebRTC probe

This macOS ARM64 probe isolates browser negotiation and decoded-frame counts from the application UI. It uses CEFFX commit `d8341945cbecf2e73ba9b9e050ad32dce49b5206`, upstream Java artifact `1.0.0-20261112.230452-99` and CEF `146.0.10+g8219561+chromium-146.0.7680.179`. [Upstream build](https://github.com/techsenger/ceffx/actions/runs/43324057371)

Use the `cef/` directory from the macOS ARM64 test app image, with `Lib` and `Frameworks` alongside one another. Run the wrapper from the SSHAutoConnect checkout with the declared JDK to resolve Java dependencies and start the probe. For the generated H.264 stream Python 3.12 installs pinned peer packages in an ephemeral virtual environment. Node 22 or later reads the local DevTools statistics.

```sh
sh prototypes/ceffx-kvm/probe.sh /Applications/SSHAutoConnect.app/Contents/app/cef
```

Pass a second argument with an authorized remote console URL to inspect its connection status. The probe observes Chromium negotiation and does not automate login. Only booleans, codec name and frame counts leave the JavaScript context. The DevTools listener is local and is specific to this probe.
