using System;
using System.Diagnostics;
using System.IO;
using System.Reflection;
using System.Text;
using System.Threading;
using System.Windows.Forms;

// Sits in front of the jpackage launcher (YarmiplayTV-app.exe). A power loss during an update can leave
// app\YarmiplayTV.cfg and jars full-size but all zeros, and the jpackage launcher then exits 1 before Java
// starts. This process checks the tree and rolls back, or finishes a rename, before that launcher runs.
// The string YPTVGUARD is how the packaging task tells this exe from the jpackage one. It is UTF-16 in the binary.
class LaunchGuard {
    const string GuardId = "YPTVGUARD";
    const string InnerExe = "YarmiplayTV-app.exe";
    const string MarkerName = ".install-complete";

    [STAThread]
    static int Main(string[] args) {
        try {
            return Run(args);
        } catch (Exception ex) {
            Fail(ex.Message, args);
            return 1;
        }
    }

    static int Run(string[] args) {
        string self = Assembly.GetExecutingAssembly().Location;
        string ownDir = Path.GetDirectoryName(self);
        string install = null;
        var forward = new System.Collections.Generic.List<string>();
        for (int i = 0; i < args.Length; i++) {
            if (string.Equals(args[i], "--recover-install", StringComparison.OrdinalIgnoreCase) && i + 1 < args.Length) {
                install = args[++i];
                continue;
            }
            forward.Add(args[i]);
        }
        if (string.IsNullOrEmpty(install)) install = ownDir;
        bool fromCopy = !SamePath(ownDir, install);
        if (!fromCopy && NeedsRecover(install)) {
            string temp = Path.Combine(Path.GetTempPath(), "YarmiplayTV-recover-" + Process.GetCurrentProcess().Id + ".exe");
            File.Copy(self, temp, true);
            ProcessStartInfo relaunch = new ProcessStartInfo();
            relaunch.FileName = temp;
            relaunch.UseShellExecute = false;
            // The copy must not keep the install folder as its current directory, or Windows refuses to rename it.
            relaunch.WorkingDirectory = Path.GetTempPath();
            relaunch.Arguments = "--recover-install " + Quote(install) + " " + Join(forward);
            Process.Start(relaunch);
            return 0;
        }
        if (fromCopy) {
            // The original guard is still exiting and holding the directory. Give it a moment.
            Thread.Sleep(400);
        }
        if (NeedsRecover(install)) Recover(install);
        if (!Healthy(install)) {
            Fail("YarmiplayTV's last update didn't finish, and there is no previous version to restore. Download YarmiplayTV again and run the installer.", args);
            return 1;
        }
        string inner = Path.Combine(install, InnerExe);
        if (!File.Exists(inner)) {
            Fail("YarmiplayTV is missing its launcher (" + GuardId + ").", args);
            return 1;
        }
        ProcessStartInfo start = new ProcessStartInfo();
        start.FileName = inner;
        start.WorkingDirectory = install;
        start.UseShellExecute = false;
        start.Arguments = Join(forward);
        Process child = Process.Start(start);
        if (child == null) {
            Fail("Couldn't start YarmiplayTV.", args);
            return 1;
        }
        child.WaitForExit();
        return child.ExitCode;
    }

    static bool NeedsRecover(string install) {
        string staging = Sibling(install, ".new");
        string rollback = Sibling(install, ".prev");
        if (StagingReady(staging)) return true;
        if (!Healthy(install) && Healthy(rollback)) return true;
        if (Healthy(install) && Directory.Exists(staging) && !StagingReady(staging)) return true;
        return false;
    }

    static void Recover(string install) {
        string staging = Sibling(install, ".new");
        string rollback = Sibling(install, ".prev");
        if (StagingReady(staging)) {
            TryFinishSwap(install, staging, rollback);
            return;
        }
        if (!Healthy(install) && Healthy(rollback)) {
            TryRestore(install, rollback, staging);
            return;
        }
        if (Healthy(install) && Directory.Exists(staging)) {
            MoveData(Path.Combine(staging, "data"), Path.Combine(install, "data"));
            DeleteDir(staging);
        }
    }

    static void TryFinishSwap(string dest, string staging, string rollback) {
        bool moved = MoveData(Path.Combine(dest, "data"), Path.Combine(staging, "data"));
        bool destExisted = Directory.Exists(dest);
        bool destWasHealthy = destExisted && Healthy(dest);
        try {
            if (destExisted) {
                if (destWasHealthy) {
                    DeleteDir(rollback);
                    if (!MoveDir(dest, rollback)) throw new IOException("Couldn't move the current install aside");
                } else {
                    DeleteDir(dest);
                    if (Directory.Exists(dest)) throw new IOException("Couldn't remove the damaged install");
                }
            }
            if (!MoveDir(staging, dest)) throw new IOException("Couldn't switch to the new version");
        } catch (Exception ex) {
            Log(dest, "Couldn't switch folders: " + ex.Message);
            if (!Directory.Exists(dest) && destWasHealthy) MoveDir(rollback, dest);
            if (moved && Directory.Exists(dest)) MoveData(Path.Combine(staging, "data"), Path.Combine(dest, "data"));
        }
    }

    static void Log(string install, string message) {
        try {
            string parent = Path.GetDirectoryName(install);
            if (string.IsNullOrEmpty(parent)) return;
            string name = Path.GetFileName(install.TrimEnd('\\'));
            if (name.EndsWith(".new")) name = name.Substring(0, name.Length - 4);
            if (name.EndsWith(".prev")) name = name.Substring(0, name.Length - 5);
            string path = Path.Combine(parent, name + "-update.log");
            File.AppendAllText(path, DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + " " + message + Environment.NewLine);
        } catch (Exception) { }
    }

    static void TryRestore(string dest, string rollback, string staging) {
        bool moved = MoveData(Path.Combine(dest, "data"), Path.Combine(rollback, "data"));
        try {
            DeleteDir(dest);
            if (Directory.Exists(dest)) throw new IOException("Couldn't remove the damaged install");
            if (!MoveDir(rollback, dest)) throw new IOException("Couldn't restore the previous version");
            if (Directory.Exists(staging)) {
                MoveData(Path.Combine(staging, "data"), Path.Combine(dest, "data"));
                DeleteDir(staging);
            }
        } catch (Exception) {
            if (!Directory.Exists(dest)) MoveDir(rollback, dest);
            if (moved && Directory.Exists(dest)) MoveData(Path.Combine(rollback, "data"), Path.Combine(dest, "data"));
        }
    }

    static bool StagingReady(string staging) {
        if (!Directory.Exists(staging)) return false;
        string marker = Path.Combine(staging, MarkerName);
        if (!File.Exists(marker) || new FileInfo(marker).Length == 0 || AllZero(marker)) return false;
        return Healthy(staging);
    }

    static bool Healthy(string dir) {
        if (string.IsNullOrEmpty(dir) || !Directory.Exists(dir)) return false;
        string exe = Path.Combine(dir, "YarmiplayTV.exe");
        if (!File.Exists(exe) || new FileInfo(exe).Length == 0 || AllZero(exe)) return false;
        string cfg = Path.Combine(dir, "app", "YarmiplayTV.cfg");
        if (!File.Exists(cfg) || new FileInfo(cfg).Length == 0 || AllZero(cfg)) return false;
        string inner = Path.Combine(dir, InnerExe);
        string innerCfg = Path.Combine(dir, "app", "YarmiplayTV-app.cfg");
        if (File.Exists(inner) && (!File.Exists(innerCfg) || new FileInfo(innerCfg).Length == 0 || AllZero(innerCfg))) return false;
        string app = Path.Combine(dir, "app");
        if (!Directory.Exists(app)) return false;
        string[] jars = Directory.GetFiles(app, "*.jar", SearchOption.AllDirectories);
        if (jars.Length == 0) return false;
        foreach (string jar in jars) {
            if (new FileInfo(jar).Length == 0 || AllZero(jar)) return false;
        }
        return true;
    }

    static bool AllZero(string path) {
        if (!File.Exists(path)) return true;
        long length = new FileInfo(path).Length;
        if (length <= 0) return true;
        int take = (int)Math.Min(8192, length);
        byte[] buf = new byte[take];
        using (FileStream fs = File.OpenRead(path)) {
            int n = fs.Read(buf, 0, take);
            if (n <= 0) return true;
            for (int i = 0; i < n; i++) if (buf[i] != 0) return false;
            if (length > n) {
                int tailTake = (int)Math.Min(8192, length - n);
                fs.Seek(-tailTake, SeekOrigin.End);
                int m = fs.Read(buf, 0, tailTake);
                for (int i = 0; i < m; i++) if (buf[i] != 0) return false;
            }
        }
        return true;
    }

    static bool MoveData(string from, string to) {
        if (!Directory.Exists(from) || Directory.Exists(to)) return false;
        string parent = Path.GetDirectoryName(to);
        if (!string.IsNullOrEmpty(parent) && !Directory.Exists(parent)) Directory.CreateDirectory(parent);
        return MoveDir(from, to);
    }

    static bool MoveDir(string from, string to) {
        for (int i = 0; i < 25; i++) {
            try {
                if (!Directory.Exists(from) || Directory.Exists(to)) return false;
                Directory.Move(from, to);
                return true;
            } catch (Exception) {
                Thread.Sleep(200);
            }
        }
        return false;
    }

    static void DeleteDir(string path) {
        for (int i = 0; i < 25; i++) {
            try {
                if (Directory.Exists(path)) Directory.Delete(path, true);
                return;
            } catch (Exception) {
                Thread.Sleep(200);
            }
        }
    }

    static string Sibling(string dir, string suffix) {
        return Path.Combine(Path.GetDirectoryName(dir), Path.GetFileName(dir) + suffix);
    }

    static bool SamePath(string a, string b) {
        return string.Equals(Path.GetFullPath(a).TrimEnd('\\'), Path.GetFullPath(b).TrimEnd('\\'), StringComparison.OrdinalIgnoreCase);
    }

    static void Fail(string message, string[] args) {
        bool version = false;
        if (args != null) {
            foreach (string arg in args) {
                if (string.Equals(arg, "--version", StringComparison.OrdinalIgnoreCase)) version = true;
            }
        }
        if (version) Console.Error.WriteLine(message);
        else MessageBox.Show(message, "YarmiplayTV", MessageBoxButtons.OK, MessageBoxIcon.Error);
    }

    static string Join(System.Collections.Generic.List<string> args) {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < args.Count; i++) {
            if (i > 0) line.Append(' ');
            line.Append(Quote(args[i]));
        }
        return line.ToString();
    }

    static string Quote(string arg) {
        if (arg.Length > 0 && arg.IndexOf(' ') < 0 && arg.IndexOf('\t') < 0 && arg.IndexOf('"') < 0) return arg;
        StringBuilder quoted = new StringBuilder();
        quoted.Append('"');
        int slashes = 0;
        foreach (char c in arg) {
            if (c == '\\') { slashes++; continue; }
            if (c == '"') quoted.Append('\\', slashes * 2 + 1);
            else quoted.Append('\\', slashes);
            slashes = 0;
            quoted.Append(c);
        }
        quoted.Append('\\', slashes * 2);
        quoted.Append('"');
        return quoted.ToString();
    }
}
