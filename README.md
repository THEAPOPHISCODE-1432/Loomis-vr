<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/logo-dark.svg">
    <img src="assets/readme/logo-light.svg" alt="Loomis" width="420">
  </picture>
</p>

<p align="center">
  <img src="assets/readme/hero.svg" alt="Loomis: Cardboard VR, spatial screen." width="100%">
</p>

Slide your phone into the simplest VR headset you can find, cardboard or plastic. **Loomis** turns the Android apps on your phone into 3D windows floating in your room. Grab them with your hand, resize them, push them far away. If you like, the room fades out and a lake view appears in its place.

No extra hardware: head tracking, hand tracking and the view of the real world all come from the phone's own camera.

**What you need:** an Android 13+ phone, a cardboard-style headset, and the free [Shizuku](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api) app (no root; start it once via wireless debugging, and again after each reboot) to open apps as windows inside VR. Without Shizuku, VR, hand tracking, the environments and the PC screen still work; only other apps as windows need it. Room scanning also needs Google Play Services for AR (ARCore).

<!-- Demo video: in the GitHub README editor, put the cursor on the blank line below and drag loomis-demo.mp4 into the editor. -->

<p align="center">
  <sub>Demo video (sound on).</sub>
</p>

## What you can do

- **Real Android apps:** YouTube, a browser, shopping apps; anything installed on the phone opens in a window and works as if you were touching it. Up to three windows at once.
- **Your PC screen:** With the companion app (or the scripts) on a Windows PC, the computer's screen appears as another floating window, live. Connect over the same Wi-Fi, or through a USB cable for lower delay and a sharper picture. It is a view-only window: touches and keys are not sent back to the PC.
- **Your room or a landscape:** With the camera view you stay in your own room. Pick one of 13 environments in the Environments tab: the generated Lake, Moon and Dunes landscapes, 360° photo panoramas of a forest, a sunny meadow, sunset sea rocks, a snowy night and an open sky, or five looping 360° videos with sound: a waterfall in a cave (Crystal falls), the view from Tower Bridge in London, a park pond, a pebbly beach and a temple courtyard (Doi Suthep). The videos are bundled inside the app, so they play without internet or storage permission; the sound comes from the phone's speakers while the video is on screen (change the volume with the phone's volume keys). A video stops when you pick another environment or leave VR, and starts again from the beginning when you pick it. With the camera view, the environment blend slowly turns the room into the lake, moon or dune landscape.
- **Cinema mode:** The window becomes a giant screen in front of you and the surroundings go dark. This works for app windows and the PC screen alike.
- **Room memory:** Scan your room once; Loomis saves the walls and finds them again the next time, so you don't have to scan every time (see Room memory below).

## Screenshots

<p align="center">
  <img src="assets/readme/pc-stream-beach.jpg" alt="The PC screen as a floating window over a beach environment, showing the Windows desktop with Loomis Stream sharing live" width="100%">
  <br>
  <sub>Your PC screen floating next to you, over a beach environment.</sub>
</p>

<p align="center">
  <img src="assets/readme/pc-tab-sunset.jpg" alt="The PC screen tab in VR: the PC address, the Open PC screen button and the auto-open switch, over a sunset beach" width="100%">
  <br>
  <sub>The PC screen tab: type the address shown in Loomis Stream on the PC, then open the window.</sub>
</p>

<details>
<summary><b>More screenshots</b> (frames from the demo video, recorded through the headset)</summary>
<p align="center">
  <img src="assets/readme/demo-apps.jpg" alt="Android apps floating in the room as a grid, with the hand pointer" width="49%">
  <img src="assets/readme/demo-window.jpg" alt="An app window floating above the desk, with the hand pointer and the window toolbar" width="49%">
  <br>
  <img src="assets/readme/demo-lake.jpg" alt="Lake environment with an app window and the wrist menu" width="49%">
  <img src="assets/readme/demo-windows.jpg" alt="Two app windows side by side in the room, one moved with the hand" width="49%">
</p>
</details>

## Gestures

No controller needed. The camera sees your hand; your fingertips show up as blue dots and turn green when they touch.

| | Gesture | What it does |
|:-:|---|---|
| <img src="assets/readme/g-pinch.svg" width="56" alt=""> | **Touch thumb and index finger together** | Clicks. Opens an app icon, presses a button. |
| <img src="assets/readme/g-drag.svg" width="56" alt=""> | **Hold the pinch and move your hand** | Drags: moves a window, scrolls a page. |
| <img src="assets/readme/g-resize.svg" width="56" alt=""> | **Grab the bottom-right corner and pull** | Resizes the window; the app re-lays out for the new size. |
| <img src="assets/readme/g-distance.svg" width="56" alt=""> | **Grab the bottom bar, move your hand forward or back** | Pushes the window away or pulls it closer (0.6 – 12 m). |
| <img src="assets/readme/g-palm.svg" width="56" alt=""> | **Turn your open palm toward you for half a second** | Opens the wrist menu: Home, Gather, Recenter, Immersion. |
| <img src="assets/readme/g-gaze.svg" width="56" alt=""> | **Look at something and wait** *(optional)* | Selects by gaze; clicks when the ring fills. Turn it on in Settings. |

If your hand isn't visible, the headset button or the volume keys work too: **volume up** selects, **volume down** returns to the home view, the **back gesture** exits. Bluetooth controllers and mice also work.

## How it works

- **ARCore** scans the room: it provides head position (6 degrees of freedom), walls, floor and the camera image. That is what keeps windows fixed in the room while you walk around them.
- **MediaPipe**'s hand tracking model finds your fingertips in the same camera image and detects the pinch.
- **Shizuku** lets apps open on virtual displays and forwards touches to them. Loomis only touches the displays it created itself; it never touches packages, files or system settings.
- **OpenGL ES** renders a separate image for each eye and corrects for lens distortion.
- **Video environments** are decoded by the phone's own hardware H.264 decoder (the same kind the PC screen uses) into a 2048×1024 equirectangular texture that the sky shader samples exactly like a photo panorama. They are stored in the APK uncompressed, so playback starts straight from the app with no unpacking or copying.

## Room memory (scan once, save for next time)

Loomis can remember the room you scanned, so you don't have to scan it every time:

1. **First time:** nothing is saved yet, so Loomis shows the normal scan screen. Look slowly around the walls and the floor, then tap **Enough** (or **Skip**). The toast says "Room saved. Grab a window...". The surfaces ARCore found (walls, floor and ceiling pieces) are written to a small text file, `room.txt`, in the app's private storage.
2. **Next time VR starts:** Loomis shows "Finding your saved room" in the camera view. Look slowly around at the walls and the floor. As soon as two walls in different directions are recognised, the saved room snaps onto the live ARCore world: the home screen comes back with "Saved room ready", and the remembered walls are used for grabbing windows, pushing them away and the outlines.
3. **If it can't be sure within about 20 seconds**, the normal scan screen appears instead (the time only counts while VR is open on screen, so a pause in another app doesn't use it up). Walls found by that scan replace the saved room. Pressing Back stops the search and returns to the home screen; use **Rescan room** in Settings to scan again.
4. To redo it on purpose, tap **Rescan room** in Settings. The new scan is saved and overwrites the old room.

How it finds the room: both scans are gravity aligned, so only the heading and the position of the saved surfaces are unknown. Loomis tries the headings that line up a detected wall with a saved wall, works out the position from the wall and floor distances, and keeps a placement only if the detected surfaces land on the saved ones, the phone ends up inside the room, and no clearly different placement fits almost as well. That last check means a very regular room can be refused (and fall back to scanning) instead of locking in the wrong place: a plain rectangular room fits equally well turned by 180 degrees. Doorways, alcoves, furniture surfaces or walls that were only partly scanned usually break the tie.

Limits: the map belongs to the room it was scanned in; in a different room locating gives up and you scan again. If the walls ever land in the wrong spot (it is best effort), tap **Rescan room** in Settings.

## PC screen (Wi-Fi or USB cable)

Your PC's screen appears as a floating window in VR. The phone connects to the PC directly, over your local Wi-Fi or through a USB cable; nothing goes through the internet.

**What you need:** for the one-file app, only a Windows PC. For the scripts: a Windows PC with ffmpeg installed once (`winget install Gyan.FFmpeg` in a terminal, or a build from https://ffmpeg.org/download.html; put `ffmpeg.exe` next to the scripts or on PATH). For Wi-Fi, the phone and PC must be on the same Wi-Fi/router. For the USB cable mode you also need `adb` on the PC once (it comes from Google's free Android Platform Tools: `winget install Google.PlatformTools` in a terminal) and USB debugging turned on on the phone (Settings → Developer options → USB debugging), with a data cable (not a charge-only cable). The scripts offer to install ffmpeg and adb for you if they are missing.

### One-file Windows app: `pc/LoomisStream.exe` (recommended)

<p align="center">
  <img src="pc/preview/live-usb.png" alt="Loomis Stream on Windows, live over a USB cable" width="49%">
  <img src="pc/preview/dark-how-to-connect-wifi.png" alt="Loomis Stream How to Connect guide in dark mode" width="49%">
</p>

`pc/LoomisStream.exe` is a small Windows app (about 91 MB) that does both the USB cable mode and the Wi-Fi mode in a single file. ffmpeg and adb are packed inside it, so nothing else needs to be installed on the PC, and there are no batch files or scripts to keep together. It sends exactly the same stream to the phone as the scripts below, so it works with the app as it is.

1. **Start it:** double-click `pc/LoomisStream.exe`. The first start unpacks the video engine into `%LOCALAPPDATA%\LoomisStream\bin` and takes about 15–20 seconds ("Getting things ready"); later starts are instant. Windows SmartScreen may say "Windows protected your PC" the first time because the app is new and not code-signed: click **More info → Run anyway**. Each time the window opens it then spends a few seconds testing the video encoders on the PC and picks the most efficient one automatically (see the Settings card below).
2. **Pick the connection** with the **USB | Wi-Fi** switch at the top (USB is the default):
   - **USB (cable):** first turn on USB debugging on the phone: open **Settings → About phone**, tap **Build number** 7 times to turn on **Developer options**, then open **Settings → Developer options** and turn on **USB debugging**. Plug the phone in with a USB data cable, unlock it and tap **Allow** on the "Allow USB debugging?" prompt, and type `usb` in the phone's PC screen card. The app says "Phone connected over USB" and starts sharing by itself. The same steps are in the app under **? → USB Cable**.
   - **Wi-Fi:** the phone and PC must be on the same Wi-Fi. Pick Wi-Fi and the address panel shows the full address to type in the phone's PC screen card, **including the port** (for example `192.168.1.20:47777`, with a Copy button). Click **Start Sharing** to begin. Type it exactly as shown, colon included. If Windows Firewall asks about Loomis Stream or ffmpeg, allow it on **Private** networks; if nothing asks, run `pc/allow-in-firewall.bat` once as administrator. Setting the Wi-Fi network to "Private" in Windows network settings also helps.
3. **In VR:** tap the **monitor icon** and **Open PC screen**, as usual. The app shows "Sharing to your phone" with the encoder in use, the live bitrate, the elapsed time and a small throughput graph. **Activity** in the footer opens the log, and the round **?** button opens **How to Connect**: short numbered steps for the connection you are using (the USB Cable guide starts with turning on Developer options and USB debugging on the phone), with its own **USB Cable | Wi-Fi** switch to read the other one.
4. **To stop:** click **Stop Sharing**. Closing the window stops the stream and frees the port.

**Settings card** (the four rows at the bottom, always visible): each mode keeps its own profile. USB starts at 60 fps, 1080p, High quality (10 Mbps average, 16 Mbps peak); Wireless starts at 60 fps, 720p, Balanced (8 Mbps). FPS can be 60, 45 or 30, resolution 1080p or 720p, and quality High, Balanced or Low. The fourth row, **Encoder**, shows the current choice (for example "Auto (Quick Sync)") and opens **Advanced Settings**, a panel inside the app: **Auto (recommended)** is always the first option, followed only by the encoders that were found working on this PC, each with its measured speed and CPU cost per frame; encoders that are not available are not offered at all and are named only in a small footnote under the list ("Not available on this PC: ..."). A choice applies to the current connection mode only: USB and Wi-Fi keep separate choices. The card and the encoder list are locked while sharing (the panel then says "Stop sharing to change the encoder."). Each time the window opens, the app tests the video encoders that exist on the PC (NVIDIA NVENC, AMD, Intel Quick Sync and the CPU encoder) by encoding the same short 1080p clip with the same options the stream uses. For each one it measures the real encoding speed and how many CPU cores it keeps busy, and from those it works out how much CPU that encoder needs to hold 60 fps. **Auto** (the default) chooses for efficiency, not raw speed: an encoder must reach at least 1.5× the target frame rate (90 fps for a 60 fps stream) so the stream never stutters, and among those the one with the lowest CPU cost per frame wins; if two are within 10% on CPU cost, the faster one wins for extra headroom. If none reaches 90 fps, the fastest one that works is used. In practice this favours Intel Quick Sync, AMD or NVIDIA hardware encoding when they work, because they leave the PC's processor free for everything else, so the PC stays responsive and 60 fps holds steady. The test takes a few seconds; the encoder line shows "Testing..." meanwhile and then names the winner. Activity lists the speed and CPU load of every encoder (or why it is not available on this PC), then the winner in one line with its reasoning, and one line for each encoder that lost saying why Auto did not choose it. You can also pick any of the working encoders in **Advanced Settings** instead of Auto. If a hardware encoder still fails when the stream starts, the app says so in Activity and switches to the CPU encoder by itself; the Encoder row then reads "Auto (CPU)" until sharing stops. The card is locked while sharing: to change a value, stop sharing first, and the next stream uses the new one. The port is 47777, the same as the scripts. Click the **maximize** button (or double-click the title bar) to fill the screen: the whole window is scaled up so buttons and text are easier to click, and everything still fits with Activity open; click it again to restore.

**Screen capture:** the app grabs the screen on the graphics card (Windows Desktop Duplication, the ffmpeg `ddagrab` input), so the processor stays free for other work, and falls back by itself to the older GDI capture (`gdigrab`) only on PCs where GPU capture cannot start (for example an old graphics driver or a remote desktop session). The difference is large on slower PCs: on the test PC (Core i5-6500, Radeon RX 550) `gdigrab` delivered only 32–39 fps at 1080p with every encoder, which made the whole desktop laggy and the VR picture judder, while the GPU capture path held a steady 60 fps with every encoder at about 0.65 of one CPU core. When the fallback is used, Activity says so in one line ("GPU screen capture could not start on this PC (...); using the compatible capture method instead.") and later connections go straight to the compatible capture for the rest of the session. Activity also names the capture and encoder every stream starts with, for example "Starting capture: 1920x1080 @ 60 fps, 10M average / 16M peak (Intel Quick Sync, GPU capture)."

**Light and dark:** the window follows the Windows app theme (Settings → Personalization → Colors). It opens in light or dark mode to match Windows and switches by itself, with a short fade, when Windows changes theme. Screenshots of both are in `pc/preview/`.

**Rebuilding the app:** the source is in `pc/loomisstream-src/` (C#). Run `powershell -NoProfile -ExecutionPolicy Bypass -File pc\loomisstream-src\build.ps1`; it needs the .NET SDK (for the C# compiler), the .NET Framework 4.7.2 targeting pack, a Gyan ffmpeg build and the Android SDK platform-tools (or pass `-Ffmpeg` and `-PlatformTools`).

**What is packed inside:** ffmpeg (the Gyan "full" build, licensed under the GPL v3; https://ffmpeg.org) and adb, AdbWinApi.dll and AdbWinUsbApi.dll from Google's Android SDK Platform Tools (Apache License 2.0). If you give the exe to someone else, ffmpeg's GPL v3 licence applies to the bundle too: pass it on together with its licence and a way to get its source (https://ffmpeg.org/download.html).

### The PC scripts (alternative)

The three PC scripts below send the same H.264 stream to the phone, so the app works with any of them too:

- `pc/start-pc-stream-usb.bat` — sends the picture through the USB cable: the lowest delay and the sharpest picture, no Wi-Fi lag or stutter, and the phone's Wi-Fi radio stays free. On a PC with an Intel graphics chip that supports Quick Sync (HD 530 / 6th-gen Core and newer) the video is encoded on the graphics chip, which keeps PC CPU use low; without Quick Sync an AMD Radeon card's hardware encoder takes over, and any other PC automatically uses the CPU encoder, so it works with any graphics card (Intel, NVIDIA or AMD). It accepts the phone's connection only through the cable (the helper listens on the PC's localhost address only) and stops the stream within about a second when the phone leaves USB, so the picture can never fall back to Wi-Fi unseen. It needs `pc/pc-stream-usb.ps1` next to it; keep the two files together.
- `pc/start-pc-stream-gpu.bat` — over Wi-Fi, capturing and encoding on an AMD graphics card (RX 500 series or newer). Much lower CPU load, so the PC stays cool and quiet. It needs `pc/pc-stream-gpu.ps1` next to it; keep the two files together.
- `pc/start-pc-stream.bat` — over Wi-Fi, the original CPU version that works on every PC (Intel, NVIDIA or AMD). Use it if the GPU script says your PC has no AMD GPU support.

### Steps over Wi-Fi

1. **PC:** double-click `pc/start-pc-stream-gpu.bat` (or `pc/start-pc-stream.bat` on a PC without a recent AMD graphics card). It prints an address marked `USE THIS ONE`, then waits with "Waiting for the phone to connect on port 47777". Keep this window open while sharing.
2. **Phone:** open Loomis, scroll to the **PC screen (Wi-Fi or USB cable)** card and type that address (for example `192.168.1.20`; the port 47777 is added automatically). Tap Done on the keyboard. The card now says "Saved. The PC stream window should show 192.168.1.20:47777".
3. **In VR:** tap the **monitor icon** (second button from the top in the left tab bar) and tap **Open PC screen**. The window shows "Connecting to ..." and, about a second after the PC starts capturing, the desktop appears. The stream state is written under the "PC screen" title until the picture covers it.
4. **To stop:** close the window, or leave VR. The PC script goes back to waiting for the next connection.

If nothing connects, the PC window and a popup in VR say why ("No PC sharing on ...", "... is not reachable", "... is not answering"); see Troubleshooting below.

### Steps over a USB cable

1. **Prepare once:** on the phone turn on Settings → Developer options → **USB debugging**. On the PC run `pc/start-pc-stream-usb.bat`; if ffmpeg or adb is missing it offers to install them (press `Y`, needs internet once).
2. **Phone:** open Loomis, scroll to the **PC screen (Wi-Fi or USB cable)** card, type exactly `usb` and tap Done. The card says "Saved: USB cable. Run start-pc-stream-usb.bat on the PC".
3. **Connect:** plug the phone into the PC with a USB **data** cable, unlock it, and tap **Allow** on the "Allow USB debugging?" prompt. The PC window changes to "Phone connected over USB".
4. **In VR:** tap the **monitor icon** and **Open PC screen**. The window says "Connecting over USB cable", then "Live over USB cable" once the picture is there; the PC tab of the home screen shows "PC over USB cable".
5. **To stop:** close the window or unplug the cable; the PC script waits for the phone again. Type a Wi-Fi address back in the card to return to Wi-Fi.

How it works: the phone connects to its own localhost address and `adb reverse` carries that connection through the cable to the PC. The helper listens on the PC's localhost address only (127.0.0.1), which is where the tunnel delivers the phone's connection, and every adb command it runs is aimed at the USB device only, so the picture can only ever travel through the cable: nothing is reachable over Wi-Fi or the network, no firewall rule is needed, and a phone that still has the PC's Wi-Fi address typed in cannot connect to this window (it gets "No PC sharing on ..." and must be set to `usb`). **If the cable is unplugged while you are watching**, the helper stops the encoder and closes the connection at once (usually within a second) and says "USB connection lost. Waiting for the phone again ..."; the window first says "USB cable unplugged; plug it back in" and keeps trying. Plug the cable back in within about 15 seconds and the picture comes back by itself; after that the window says "USB connection lost; re-plug the cable and tap reconnect" and the circular-arrow button reconnects. The PC script re-creates the tunnel by itself when the phone comes back. If you open the PC screen before plugging the cable in, the window keeps trying for about 15 seconds so you can plug it in afterwards; after that the message says there is no USB stream — tap the circular-arrow button in the window to try again. USB mode needs no root and does not use Shizuku.

USB profile settings (top of `start-pc-stream-usb.bat`): `FPS=60`, `MAXW=1920`, `MAXH=1080`, `BITRATE=16M`, `AVGBITRATE=10M`, `BUFSIZE=4M`, `INTRA=1`, `ENCODER=auto`. The cable carries far more than 16 Mbps without effort, so the sharper, higher-bitrate picture adds no delay. `AVGBITRATE` is the speed the stream aims for on average while `BITRATE` is the peak it may burst to: on a still desktop (no video, no scrolling) the stream then drops to a few Mbps, while moving video can still use up to `BITRATE`. Set `AVGBITRATE` equal to `BITRATE` for a constant rate.

PC and phone load: `ENCODER=auto` first tries Intel Quick Sync (the video encoder built into Intel graphics chips, HD 530 and newer), then the AMD hardware encoder on a Radeon card, and otherwise the CPU encoder. The PC window names the one in use: "Encoder: Intel Quick Sync (graphics chip)", "Encoder: AMD hardware encoder (graphics card)" or "Encoder: CPU (libx264)". Measured on the test PC (Core i5-6500, Intel HD 530 driving the monitor, plus a Radeon RX 550) streaming a 1080p desktop at 60 fps, the whole PC side used about 0.6–0.75 of one CPU core with Quick Sync, about 0.7–0.85 with AMD, and about 1.1–1.2 with the CPU encoder; on the same moving test video at 16 Mbps all three gave practically the same picture quality (about 31.4–31.5 dB PSNR and 0.98 SSIM). The remaining CPU work is screen capture and colour conversion, which every PC-side encoder needs, so the graphics chip that drives the monitor (Quick Sync here) has a small edge. If a hardware encoder is missing, the graphics driver is old, or it stops before the first frame, the script says so and falls back on its own (at stream start it switches to the CPU encoder on the same connection). Set `ENCODER=x264` to force the CPU encoder, `ENCODER=qsv` to require Quick Sync, or `ENCODER=amf` to require AMD hardware. With `AVGBITRATE=10M` (peak 16M) the stream sent on a still desktop dropped from about 15 Mbps to about 2.6 Mbps with no visible quality loss (31.34 dB against 31.47 dB on the moving test clip), so the USB link and the phone's decoder have far less to do while nothing moves. On the phone the picture is decoded by the phone's hardware video decoder at any of these settings; if the phone gets warm or the rest of VR slows down, lower `FPS` to 45 or 30 and/or `BITRATE` to `12M` — the phone then has fewer frames and fewer bits to handle.

### Controls and settings

- Bottom bar of the window: near/far buttons move it, -/+ and the corner grip resize it, the screen button toggles cinema mode (giant screen), the circular-arrow button reconnects. The window is view-only: taps, drags and a Bluetooth keyboard are not sent to the PC. There is no audio.
- "Open PC screen when VR starts" (on the start screen and in the PC tab) opens the window automatically when VR launches.
- Leave the address field empty on the start screen to turn the feature off.
- Putting VR in the background stops the stream; coming back resumes it.
- Script settings at the top of the Wi-Fi scripts: `FPS=60`, `MAXW=1280`, `MAXH=720`, `BITRATE=8M`, `BUFSIZE=2M`, `INTRA=1` (the GPU script also has `MONITOR=0`, the display to capture: 0 is the main one, 1 the second). The USB script has its own, higher profile (see above). `BITRATE` is the peak the stream may use when the screen changes (a mostly still desktop stays well below it); `BUFSIZE` limits how much may arrive in one burst. Raise `MAXW`/`MAXH` (for example 1920/1080) for a sharper picture if the PC and network are strong. `INTRA=1` refreshes the picture in small pieces every second instead of sending a big keyframe; set `INTRA=0` only if the picture shows blocks, and lower `FPS`/`MAXH` if it is still too heavy.

### If VR feels slow or choppy

The stream uses the phone's video decoder, GPU and Wi-Fi radio on top of the camera, tracking and 3D rendering. On a warm or busy phone this can pull down the frame rate of the whole VR view, especially at 1080p.

- Close the PC window when you are not looking at it: closing it stops the stream and the decoder completely. When the window is only hidden (home screen, app windows, room scanning), the stream stops by itself after 10 seconds and reconnects in about a second when the window is in view again.
- Use the default 720p (`MAXW=1280`, `MAXH=720`). If it is still choppy, lower `FPS` to 30 in the PC script you use; desktop work looks fine at 720p30.
- On a crowded or weak Wi-Fi, lower `BITRATE` to `4M` (and `BUFSIZE` to `1M`); on a strong 5 GHz link you can try `BITRATE=12M` for an even sharper, steadier picture.
- Use a 5 GHz Wi-Fi network with phone and PC close to the router. 2.4 GHz adds lag and stutter. If Wi-Fi is the problem, switch to the USB cable mode above: it takes Wi-Fi out of the path completely.
- Let the phone cool down if it is warm; Loomis pauses the camera at 43 °C and closes VR at 47 °C.

**To see where the time goes**, connect the phone to a computer with USB debugging on and run `adb logcat -s Loomis`. Every two seconds the app prints two lines:
- `pc stream: 60 fps, dropped 0, decode 9 ms avg, 24 ms max` — what arrived and how long the phone took to decode it. Fewer than 60 fps or a growing `dropped` count means the phone or the Wi-Fi can't keep up; a high `decode` value means the phone's decoder is the bottleneck.
- `frame: 60/s worst=18ms` — the VR view's own frame rate; if it drops while the PC window is open, the phone is overloaded and a lower `FPS` helps.

### Troubleshooting

| What you see | What to do |
| --- | --- |
| "No PC sharing on ...; start the PC stream" | Nothing is listening at that address: the PC script window (`start-pc-stream-gpu.bat` or `start-pc-stream.bat`) must be open and say "Waiting for the phone to connect". If it is, Windows Firewall is blocking the phone: right-click `pc/allow-in-firewall.bat`, choose "Run as administrator" once (it allows incoming TCP port 47777), or click Allow when Windows asks about ffmpeg. Also set the Wi-Fi network to "Private" in Windows network settings. |
| "... is not reachable (check the address and Wi-Fi)" | Wrong address, or phone and PC are on different networks. Type the address marked `USE THIS ONE`, turn off mobile data and guest Wi-Fi on the phone, and disable "AP isolation" on the router if it is on. |
| "... is not answering (check the PC firewall)" | The PC's firewall silently drops the connection. Run `pc/allow-in-firewall.bat` as administrator and make sure the network is set to "Private". If you are running `start-pc-stream-usb.bat` instead of a Wi-Fi script, the PC screen card still holds the PC's Wi-Fi address: type `usb` in the card (tap Done), then reopen the PC screen or tap the circular-arrow button. The USB script only answers the address `usb`; the PC's Wi-Fi address is refused on purpose. |
| Script says "Port 47777 is already in use" | Another copy of the stream script (or another program) is running. Close it first. |
| Window stays on "Connecting to ..." or "Waiting for the PC to listen on ..." | The phone retries for about 6 seconds. If the PC script is not started yet, start it now: the window connects as soon as it listens. Otherwise the message changes to one of the lines above; after fixing the cause, tap the circular-arrow button in the window's bottom bar to reconnect. |
| Picture stutters or lags behind | Use 5 GHz Wi-Fi. On a weak link lower `BITRATE` to `4M` and `BUFSIZE` to `1M` in the PC script; on a warm or slow phone lower `FPS` to 30. Check the two log lines above to see which side is behind. |
| Green or grey blocks stay on the picture | Set `INTRA=0` in the PC script and restart it (falls back to a normal keyframe every second). |
| GPU script says "This ffmpeg has no AMD GPU capture/encoder support, or the PC has no AMD graphics card" | The GPU path needs an AMD graphics card (RX 500 series or newer) and an ffmpeg build with AMF filters (the gyan build has them). Use `pc/start-pc-stream.bat` instead; it works on every PC and sends the same stream. |
| "ffmpeg was not found on this PC" | That PC doesn't have ffmpeg yet. Run the script again and press `Y` when it offers to install it with winget (one time, about a minute); or type `winget install Gyan.FFmpeg` in a new terminal; or put `ffmpeg.exe` next to the scripts. |
| USB script says "Encoder: CPU (libx264)", "Quick Sync is not available on this PC" or "AMD hardware encoding is not available on this PC" | No hardware encoder could be used. Quick Sync needs an Intel graphics chip (HD 530 / 6th-gen Core or newer) with a current driver; AMD hardware encoding needs a Radeon card with current drivers and an ffmpeg build with AMD AMF support (the gyan build has it). It still works on the CPU encoder. Installing the latest graphics driver for that chip may enable it; the PC window then says "Encoder: Intel Quick Sync (graphics chip)" or "Encoder: AMD hardware encoder (graphics card)". |
| "Hardware encoding stopped before the first frame; using the CPU encoder instead ..." | The graphics driver refused the hardware encoder when the stream started. The app or script switched to the CPU encoder by itself, so there is nothing else to do; updating the graphics driver may make hardware encoding work. |
| App says "GPU screen capture could not start on this PC (...); using the compatible capture method instead." | Windows refused the GPU desktop capture (for example an old graphics driver, a remote desktop session, or a display output that cannot be duplicated). The app switched to the compatible capture, which works everywhere but runs on the processor and may not reach 60 fps on slower PCs; the rest of the session stays on it. Updating the graphics driver and watching the main display directly (not through remote desktop) usually brings GPU capture back. |
| AMD encoder line appears and the console shows "The current GPU in use does not support H.264 B-frame encoding" | Harmless note from the AMD driver: the stream is sent without B-frames on purpose, because they add delay. The picture is not affected. |
| "adb was not found on this PC" (USB script) | Press `Y` to install Android Platform Tools with winget, or run `winget install Google.PlatformTools` in a new terminal. Or download Platform Tools from https://developer.android.com/tools/releases/platform-tools and put `adb.exe`, `AdbWinApi.dll` and `AdbWinUsbApi.dll` next to the scripts. The Wi-Fi scripts do not need adb. |
| "No PC stream over USB; run start-pc-stream-usb.bat" | The USB script is not running, the cable came loose, or the tunnel was lost. Keep the USB script window open, check the cable, then tap the circular-arrow button in the window to reconnect. |
| PC picture keeps playing after the USB cable is unplugged | It should not with the current `pc/pc-stream-usb.ps1`: make sure the PC window was started with `start-pc-stream-usb.bat` and not a Wi-Fi script, and that the phone's PC screen card says `usb` (not the PC's Wi-Fi address — the USB script does not answer Wi-Fi addresses at all). The USB helper stops the stream within about a second after the phone leaves USB; the picture can then only come back by itself if the cable is plugged in again. |
| USB script stays on "Waiting for the phone over USB ..." | The line printed under it says what adb sees on the cable. "Phone found, but this PC is not allowed yet": unlock the phone and tap Allow on the "Allow USB debugging?" prompt (tick "Always allow from this computer"). "No phone found over USB yet": use a data cable (not charge-only), turn on Settings → Developer options → USB debugging, change the phone's USB mode to File transfer when the notification shows up, and plug the cable in again. "Phone is shown as offline": unplug and plug the cable in again. "adb could not create the USB tunnel": update Android Platform Tools on the PC and run the script again. A phone that is only connected for wireless debugging does not count — the cable must show up in adb (you can check with `adb devices` in a terminal). |
| An app window stays empty, says "… didn't open in a window", or "… is already open on the phone" | The app refused to start a second copy on the virtual screen (some apps allow only one window, or are already open on the phone). Close the app on the phone and try again, or long-press its icon in VR to bring it up on the phone. |

The scripts are Windows batch files. `start-pc-stream-gpu.bat` uses AMD's GPU filters in ffmpeg (`vsrc_amf` for screen capture, `vpp_amf` for scaling and colour conversion, `h264_amf` for encoding), so capture, scaling and encoding all happen on the graphics card without copying frames through system memory. The helper `pc-stream-gpu.ps1` owns port 47777, waits for the phone, and starts ffmpeg at the moment the phone connects; this matters because the AMD capture begins grabbing frames as soon as ffmpeg starts, so starting it earlier would leave a backlog of old frames that gets sent in a burst on connect. On the test PC (Radeon RX 550, Core i5-6500) the GPU path held 60 fps at about 0.5 CPU-seconds per 6 seconds of video, while the CPU path below used about 5.4 CPU-seconds and reached only 37 fps in the same test. On macOS or Linux use the CPU options with your platform's screen-grab input (for example `avfoundation` or `x11grab`) and output `tcp://0.0.0.0:47777?listen=1&tcp_nodelay=1`.

How it keeps latency low and the picture smooth: `start-pc-stream.bat` captures with `gdigrab` and encodes H.264 Baseline with x264 `ultrafast` + `tune zerolatency`, no B-frames and no lookahead, sent as raw Annex B over TCP with no container and no sender buffering. The GPU script sends the same kind of stream: H.264 Main from `h264_amf` in low-latency mode with no B-frames, a single frame of encoder delay and intra-refresh on by default; on a live 720p60 capture the only large frame is the first keyframe (about 75 KB), and every later frame stays under about 26 KB. With `INTRA=1` the encoder refreshes the picture a little at a time instead of sending a large keyframe every second: on a live 720p60 desktop capture the largest frame dropped from 120–157 KB once per second to 20–30 KB, and the worst 100 ms burst from about 19 Mbps to about 9.5 Mbps, so there is no regular pause or data spike. The bitrate is capped at 8 Mbps with a 2 MB burst limit so a busy screen can't flood the Wi-Fi. The phone connects out (it never listens), asks the hardware decoder for low-latency mode where the phone supports it, and decodes straight into the window's texture with no frame queue in the app; the socket receive buffer is small so a stall drops stale frames instead of playing them late. Expect roughly 50–100 ms on a clean 5 GHz network.

## Privacy

- The app requests internet permission only for the optional PC screen window: it opens an outgoing TCP connection to the PC address you enter on your local network, or in USB mode to its own localhost, which `adb reverse` on the PC forwards over the cable. The phone never listens for incoming connections, no analytics or ads are involved, and nothing is sent anywhere else. If you don't use the PC screen, leave its address empty.
- Camera frames are processed in memory and never stored or sent anywhere.
- Besides the optional demo video, saved to `Movies/Loomis` on the phone, the only file it writes is `room.txt` in the app's private storage: the walls of your scanned room, used to find the room again on later starts. Nothing about the room leaves the phone.
- App backups are disabled, and preferences (including the PC screen address) stay in the app's private storage.

## Setup

1. Build: `./gradlew :app:assembleRelease` → `app/build/outputs/apk/release/app-release.apk`
   - To sign with your own key, copy `keystore.properties.example` to `keystore.properties` and fill it in. Without it the build is signed with the local debug key, which is fine for your own phone but not for distribution.
   - An APK signed with a different key than the installed Loomis app cannot be installed over it ("App not installed"). Sign with the same key, or uninstall the old app first; uninstalling resets its settings and the Shizuku permission. The package name is `com.loomis.stream`, so this build installs alongside the earlier release instead of replacing it; remove the old app once you are happy with Loomis.
2. Install [Shizuku](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api) on the phone and start it via wireless debugging (needed again after every reboot).
3. On Xiaomi / HyperOS: Developer options → **USB debugging (Security settings)** must be on, otherwise windows can't receive touches.

Requirements: Android 13+, a phone with ARCore support, and any VR headset that fits the phone. For the PC screen, a Windows PC with ffmpeg, on the same Wi-Fi or linked by USB cable (the USB script also needs adb and USB debugging; the GPU script also needs an AMD graphics card, RX 500 series or newer; the CPU scripts work on any PC) and a phone with a hardware H.264 decoder, which virtually all Android 13+ phones have.

## Limitations

- Protected content (Netflix, most banking apps) shows up black in windows.
- If the phone gets hot, the camera shuts off first, then VR closes itself (43 °C / 47 °C).
- A phone camera isn't as sharp as a dedicated headset's sensors; expect some blur and color shifts near the edges.
- The PC screen window is view-only: taps, drags and a Bluetooth keyboard don't control the PC, and audio is not streamed. One PC screen can be open at a time, and it counts toward the three-window limit.
- PC streaming has no encryption or authentication; use it only on a home or other trusted local network.
- The 360° video environments are bundled at 2048×1024 (not the 4K of the source clips) so the app stays a reasonable size; they carry the original creators' watermarks in the picture. Video uses more battery and produces more heat than the generated or photo environments, so the phone may get warm sooner while one is playing. The sound plays through the phone's speakers and there is no separate mute switch; use the phone's volume keys.

## Photo environment credits

The photo environments in `app/src/main/assets/env/` are 4096×2048 (4K) tonemapped versions of CC0 HDRIs from [Poly Haven](https://polyhaven.com): Schachen forest, Meadow, Jongensfontein rocks, Night bridge and Kloppenheim 06 (pure sky). Each is stored as a JPEG in `app/src/main/assets/env/` (full panorama plus a `_thumb` preview); the names and order are listed in `Environment.PHOTO_FILES` / `PHOTO_NAMES`. The full panoramas are stored vertically flipped on purpose: OpenGL textures have their origin at the bottom row, so an upright JPEG would appear upside down in the headset; the `_thumb` previews stay upright.

## Video environment credits

The five video environments in `app/src/main/assets/env/video/` are the "360 VR Master Series" free-download 360° clips supplied with this project: Crystal Shower Falls, London on Tower Bridge, London Park Ducks & Swans, Pebbly Beach Headland and Doi Suthep – Hard Tripod Paint. Each 4096×2048 source (about 20 Mbps, 962 MB in total) was scaled to 2048×1024 and re-encoded as H.264 High (yuv420p, original frame rate, CRF 28, keyframe every 2 s) with AAC stereo at 128 kbps: about 2–5.5 Mbps per clip and 169 MB in total. The `<name>_thumb.jpg` files are upright 384×240 previews cut from the middle of each clip, shown on the cards in the Environments tab. File names and display names are listed in `Environment.VIDEO_FILES` / `VIDEO_NAMES`.

## License

Licensed under the [GNU General Public License v3.0](LICENSE). You may use, modify and redistribute this project, but any distributed derivative work must also be released under GPL-3.0 with its source code.

---

<sub>Loomis is an independent personal project. Its interface is inspired by the window layout of spatial computing headsets, but it is not affiliated with or endorsed by Apple Inc. or any other manufacturer. Apple and Vision Pro are trademarks of Apple Inc. ARCore and MediaPipe are products of Google LLC. Apps, logos and content visible in the demo belong to their respective owners. The Inter font is licensed under the SIL Open Font License (see `app/src/main/assets/Inter-OFL.txt`).</sub>
