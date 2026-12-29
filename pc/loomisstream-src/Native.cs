using System;
using System.Runtime.InteropServices;
using Microsoft.Win32;

namespace LoomisStream
{
    // Small Win32 helpers (DPI awareness so screen capture and the window line up on scaled displays,
    // rounded corners and theme tracking for the borderless window).
    internal static class Native
    {
        [DllImport("user32.dll")]
        private static extern IntPtr SetProcessDpiAwarenessContext(IntPtr value);

        [DllImport("user32.dll")]
        private static extern bool SetProcessDPIAware();

        [DllImport("user32.dll")]
        private static extern int GetSystemMetrics(int index);

        [DllImport("dwmapi.dll")]
        private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attribute, ref int value, int size);

        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        private static extern uint RegisterWindowMessage(string message);

        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool SetHandleInformation(IntPtr handle, int mask, int flags);

        // Keeps a socket handle out of child processes (ffmpeg, adb). The .NET Framework starts children with
        // handle inheritance switched on, so a long-lived adb server spawned while sharing would otherwise keep
        // the port's listening socket open after the app closed it - and the next start would find the port
        // "already in use" until adb (or Windows) restarted. HANDLE_FLAG_INHERIT = 1, cleared to 0.
        public static void MarkHandleNonInheritable(IntPtr handle)
        {
            try
            {
                if (handle != IntPtr.Zero && handle != new IntPtr(-1)) SetHandleInformation(handle, 1, 0);
            }
            catch { }
        }

        // Asks Windows 11 to round the window corners; harmlessly ignored on older Windows versions.
        public static void TryRoundCorners(IntPtr hwnd)
        {
            try
            {
                int preference = 2; // DWMWCP_ROUND
                DwmSetWindowAttribute(hwnd, 33, ref preference, sizeof(int));
            }
            catch { }
        }

        // Windows sends this message to every top-level window when the app theme changes.
        public static int RegisterThemeMessage()
        {
            try { return (int)RegisterWindowMessage("ImmersiveColorSet"); } catch { return 0; }
        }

        // Tells Windows 10/11 to use the dark frame (shadow, native caption). Attribute 20 is the
        // current one, 19 was used by early Windows 10 builds.
        public static void TryUseDarkTitleBar(IntPtr hwnd, bool dark)
        {
            try
            {
                int value = dark ? 1 : 0;
                int hr = DwmSetWindowAttribute(hwnd, 20, ref value, sizeof(int));
                if (hr != 0) DwmSetWindowAttribute(hwnd, 19, ref value, sizeof(int));
            }
            catch { }
        }

        // True when Windows is set to dark mode for apps (Settings > Personalization > Colors).
        public static bool IsSystemDark()
        {
            try
            {
                object value = Registry.GetValue(@"HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize", "AppsUseLightTheme", 1);
                if (value is int) return (int)value == 0;
            }
            catch { }
            return false;
        }

        public static void EnableDpiAwareness()
        {
            try
            {
                // DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2 = -4
                if (SetProcessDpiAwarenessContext(new IntPtr(-4)) != IntPtr.Zero) return;
            }
            catch { }
            try { SetProcessDPIAware(); } catch { }
        }

        // Primary screen size in real pixels (used to pick the stream size).
        public static void GetPrimaryScreenSize(out int width, out int height)
        {
            width = GetSystemMetrics(0);
            height = GetSystemMetrics(1);
            if (width <= 0) width = 1920;
            if (height <= 0) height = 1080;
        }
    }
}
