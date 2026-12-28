# Loomis Stream PC screen stream (GPU) - connection helper.
#
# Used by start-pc-stream-gpu.bat; you do not run this file yourself.
#
# Why it exists: the AMD screen capture (vsrc_amf) starts grabbing frames the moment
# ffmpeg starts. If ffmpeg sat waiting for the phone for 30 seconds, the capture would
# pile up 30 seconds of old frames and send them in a fast burst once the phone
# connected. So this helper owns the network port, waits for the phone, and only then
# starts ffmpeg. Capture therefore begins at the moment the phone connects, with no
# stale backlog. When the phone disconnects, ffmpeg is stopped and the helper listens
# again.

param(
    [string]$Ffmpeg = "ffmpeg",
    [int]$Port = 47777,
    [int]$Monitor = 0,
    [int]$Fps = 60,
    [int]$Width = 1280,
    [int]$Height = 720,
    [string]$Bitrate = "8M",
    [string]$Bufsize = "2M",
    [int]$Intra = 1,
    [int]$Ir = 60
)

$ErrorActionPreference = "Stop"

# ffmpeg arguments: GPU screen capture -> GPU scale/colour conversion -> GPU H.264 encoder -> stdout
$ffArgs = @(
    "-hide_banner", "-loglevel", "warning", "-nostdin",
    "-f", "lavfi", "-i", "vsrc_amf=monitor_index=${Monitor}:framerate=${Fps}",
    "-vf", "vpp_amf=w=${Width}:h=${Height}:format=nv12:scale_type=bilinear:color_profile=bt709:in_color_range=full:out_color_range=studio",
    "-c:v", "h264_amf", "-usage", "lowlatency", "-profile:v", "main", "-quality", "speed", "-rc", "cbr",
    "-b:v", $Bitrate, "-maxrate", $Bitrate, "-bufsize", $Bufsize, "-g", "$Fps", "-max_b_frames", "0",
    "-async_depth", "1", "-latency", "1", "-preanalysis", "0", "-filler_data", "0"
)
if ($Intra -eq 1) { $ffArgs += @("-intra_refresh_mb", "$Ir") }
$ffArgs += @("-flush_packets", "1", "-f", "h264", "pipe:1")
# Quote every argument so paths with spaces, commas and colons reach ffmpeg unchanged.
$ffArgLine = ($ffArgs | ForEach-Object { '"' + $_ + '"' }) -join " "

$listener = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Any, $Port)
try {
    $listener.Start()
} catch {
    Write-Host ""
    Write-Host "  Port $Port could not be opened. Is another PC stream window still running?"
    Write-Host "  Close it and run the .bat again."
    Write-Host ""
    exit 1
}

while ($true) {
    Write-Host ""
    Write-Host "Waiting for the phone to connect on port $Port ..."
    Write-Host "Press Ctrl+C or close this window to stop."
    Write-Host ""
    $client = $listener.AcceptTcpClient()
    $client.NoDelay = $true
    $net = $client.GetStream()

    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $Ffmpeg
    $psi.Arguments = $ffArgLine
    $psi.UseShellExecute = $false
    $psi.RedirectStandardOutput = $true
    # stderr is left on this window so ffmpeg warnings stay visible
    $proc = [System.Diagnostics.Process]::Start($psi)

    $disconnected = $false
    try {
        $src = $proc.StandardOutput.BaseStream
        $buf = New-Object byte[] 65536
        while ($true) {
            $n = $src.Read($buf, 0, $buf.Length)
            if ($n -le 0) { break }
            $net.Write($buf, 0, $n)
        }
    } catch {
        # Writing to the phone failed: the phone closed the connection.
        $disconnected = $true
    }

    # Either the phone went away or ffmpeg stopped: make sure both ends are closed.
    if (-not $proc.HasExited) {
        try { $proc.Kill() } catch { }
    }
    try { [void]$proc.WaitForExit(2000) } catch { }
    try { $proc.Dispose() } catch { }
    try { $net.Close() } catch { }
    try { $client.Close() } catch { }

    if ($disconnected) {
        Write-Host "Phone disconnected. Waiting for the next connection..."
    } else {
        Write-Host "Phone disconnected or stream stopped. Waiting for the next connection..."
    }
    # Small pause so a quick reconnect does not spin the CPU.
    Start-Sleep -Milliseconds 1500
}
