// A windowless launcher for upload-calendar.ps1, so the scheduled task never flashes a window.
// install-task.ps1 compiles it with the C# compiler that comes with Windows (.NET Framework 4).
using System.Diagnostics;
using System.IO;
using System.Reflection;

class MarketHoursSyncLauncher
{
    static int Main()
    {
        string dir = Path.GetDirectoryName(Assembly.GetExecutingAssembly().Location);
        string script = Path.Combine(dir, "upload-calendar.ps1");
        var start = new ProcessStartInfo("powershell.exe",
            "-NoProfile -NonInteractive -ExecutionPolicy Bypass -File \"" + script + "\"");
        start.UseShellExecute = false;
        start.CreateNoWindow = true;
        start.WindowStyle = ProcessWindowStyle.Hidden;
        using (Process p = Process.Start(start))
        {
            p.WaitForExit();
            return p.ExitCode;
        }
    }
}
