using System;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Text;
using System.Threading;
using System.Windows;

namespace LoomisStream
{
    public static class Program
    {
        public const string AppVersion = "2.0.0";
        private const string BinVersion = "loomis-bin-2.0.0";

        // Files carried inside the exe (gzip-compressed resources) and their unpacked sizes.
        private static readonly string[] BinNames = { "ffmpeg.exe", "adb.exe", "AdbWinApi.dll", "AdbWinUsbApi.dll" };
        private static readonly long[] BinSizes = { 231078400L, 8659608L, 108184L, 73368L };

        public static int Port
        {
            get
            {
                int p;
                string raw = Environment.GetEnvironmentVariable("LOOMIS_PORT");
                if (!string.IsNullOrEmpty(raw) && int.TryParse(raw, out p) && p > 0 && p < 65536) return p;
                return 47777;
            }
        }

        private static bool HasEnvBinDir { get { return !string.IsNullOrEmpty(Environment.GetEnvironmentVariable("LOOMIS_BIN_DIR")); } }

        public static string ResolveBinDir()
        {
            string env = Environment.GetEnvironmentVariable("LOOMIS_BIN_DIR");
            if (!string.IsNullOrEmpty(env)) return Path.GetFullPath(env);
            return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "LoomisStream", "bin");
        }

        // Makes sure ffmpeg.exe, adb.exe and its two DLLs are on disk. The first run unpacks the copies
        // embedded in this exe into %LOCALAPPDATA%\LoomisStream\bin (one time only); later runs just check
        // that the files are there. LOOMIS_BIN_DIR points at an existing folder instead (for tests).
        public static string PrepareBinaries(Action<int, string> progress)
        {
            string dir = ResolveBinDir();
            if (HasEnvBinDir)
            {
                if (!Directory.Exists(dir)) throw new DirectoryNotFoundException("Tools folder not found: " + dir);
                if (!File.Exists(Path.Combine(dir, "ffmpeg.exe"))) throw new FileNotFoundException("ffmpeg.exe not found in " + dir);
                if (!File.Exists(Path.Combine(dir, "adb.exe"))) throw new FileNotFoundException("adb.exe not found in " + dir);
                progress(100, "video engine");
                return dir;
            }

            Directory.CreateDirectory(dir);
            string marker = Path.Combine(dir, ".ready");
            bool complete = false;
            try
            {
                if (File.Exists(marker) && File.ReadAllText(marker).Trim() == BinVersion)
                {
                    complete = true;
                    for (int i = 0; i < BinNames.Length; i++)
                    {
                        var fi = new FileInfo(Path.Combine(dir, BinNames[i]));
                        if (!fi.Exists || fi.Length != BinSizes[i]) { complete = false; break; }
                    }
                }
            }
            catch { complete = false; }
            if (complete) { progress(100, "video engine"); return dir; }

            try { if (File.Exists(marker)) File.Delete(marker); } catch { }

            long totalOut = 0;
            for (int i = 0; i < BinSizes.Length; i++) totalOut += BinSizes[i];
            long doneOut = 0;
            var asm = Assembly.GetExecutingAssembly();

            for (int i = 0; i < BinNames.Length; i++)
            {
                string name = BinNames[i];
                string dest = Path.Combine(dir, name);
                bool upToDate = false;
                try { var fi = new FileInfo(dest); upToDate = fi.Exists && fi.Length == BinSizes[i]; } catch { }
                if (upToDate) { doneOut += BinSizes[i]; continue; }

                string resName = name + ".gz";
                using (var res = asm.GetManifestResourceStream(resName))
                {
                    if (res == null) throw new InvalidOperationException("Bundled file missing from the app: " + resName);
                    string tmp = dest + ".tmp";
                    try { if (File.Exists(tmp)) File.Delete(tmp); } catch { }
                    using (var gz = new GZipStream(res, CompressionMode.Decompress))
                    using (var fs = new FileStream(tmp, FileMode.Create, FileAccess.Write, FileShare.None, 1048576))
                    {
                        var buf = new byte[1048576];
                        long fileDone = 0;
                        int lastPct = -1;
                        int n;
                        while ((n = gz.Read(buf, 0, buf.Length)) > 0)
                        {
                            fs.Write(buf, 0, n);
                            fileDone += n;
                            int pct = (int)Math.Min(99, (doneOut + fileDone) * 100 / totalOut);
                            if (pct != lastPct) { lastPct = pct; progress(pct, name); }
                        }
                        fs.Flush(true);
                    }
                    ReplaceFile(tmp, dest);
                }
                doneOut += BinSizes[i];
            }

            File.WriteAllText(marker, BinVersion);
            progress(100, "done");
            return dir;
        }

        private static void ReplaceFile(string tmp, string dest)
        {
            for (int attempt = 0; attempt < 4; attempt++)
            {
                try
                {
                    if (File.Exists(dest)) File.Delete(dest);
                    File.Move(tmp, dest);
                    return;
                }
                catch (IOException)
                {
                    if (attempt == 3) throw;
                    Thread.Sleep(250);
                }
                catch (UnauthorizedAccessException)
                {
                    if (attempt == 3) throw;
                    Thread.Sleep(250);
                }
            }
        }

        [STAThread]
        public static int Main(string[] args)
        {
            Native.EnableDpiAwareness();

            bool createdNew;
            using (var mutex = new Mutex(true, "Local\\LoomisStream.App.2.0", out createdNew))
            {
                if (!createdNew)
                {
                    MessageBox.Show("Loomis Stream is already running.\n\nLook for its window in the taskbar.", "Loomis Stream", MessageBoxButton.OK, MessageBoxImage.Information);
                    return 0;
                }
                try
                {
                    var app = new Application { ShutdownMode = ShutdownMode.OnMainWindowClose };
                    var window = new MainWindow();
                    return app.Run(window);
                }
                catch (Exception ex)
                {
                    try
                    {
                        string logDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "LoomisStream");
                        Directory.CreateDirectory(logDir);
                        File.AppendAllText(Path.Combine(logDir, "error.log"), DateTime.Now.ToString("s") + "  " + ex + Environment.NewLine, Encoding.UTF8);
                    }
                    catch { }
                    MessageBox.Show("Loomis Stream could not start: " + ex.Message, "Loomis Stream", MessageBoxButton.OK, MessageBoxImage.Error);
                    return 1;
                }
            }
        }
    }
}
