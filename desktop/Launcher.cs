using System;
using System.Diagnostics;
using System.IO;
using System.Reflection;
using System.Security.Cryptography;
using System.Windows.Forms;

[assembly: AssemblyTitle("CocoMic")]
[assembly: AssemblyProduct("CocoMic")]
[assembly: AssemblyCopyright("Nguyễn Công Thức")]

internal static class Launcher
{
    [STAThread]
    private static void Main()
    {
        try
        {
            string edge = FindEdge();
            if (edge == null)
                throw new InvalidOperationException("Cần cài Microsoft Edge để mở CocoMic.");

            string receiver = SaveReceiver();
            var process = new ProcessStartInfo(edge, "--app=\"" + new Uri(receiver).AbsoluteUri + "\"");
            process.UseShellExecute = false;
            using (Process.Start(process)) { }
        }
        catch (Exception error)
        {
            MessageBox.Show("Không mở được CocoMic.\n\n" + error.Message, "CocoMic",
                MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }

    private static string FindEdge()
    {
        var locations = new[] {
            Environment.GetEnvironmentVariable("ProgramFiles(x86)"),
            Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        };
        foreach (string folder in locations)
        {
            if (String.IsNullOrEmpty(folder)) continue;
            string path = Path.Combine(folder, "Microsoft", "Edge", "Application", "msedge.exe");
            if (File.Exists(path)) return path;
        }
        return null;
    }

    private static string SaveReceiver()
    {
        byte[] html;
        using (Stream source = Assembly.GetExecutingAssembly().GetManifestResourceStream("CocoMic.Receiver"))
        using (var buffer = new MemoryStream())
        {
            source.CopyTo(buffer);
            html = buffer.ToArray();
        }

        string version;
        using (var sha = SHA256.Create())
            version = BitConverter.ToString(sha.ComputeHash(html)).Replace("-", "");

        string folder = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "CocoMic");
        Directory.CreateDirectory(folder);
        string path = Path.Combine(folder, "receiver-" + version + ".html");
        if (File.Exists(path)) return path;

        string temporary = Path.Combine(folder, Path.GetRandomFileName());
        try
        {
            File.WriteAllBytes(temporary, html);
            File.Move(temporary, path);
        }
        catch (IOException)
        {
            if (!File.Exists(path)) throw;
        }
        finally
        {
            File.Delete(temporary);
        }
        return path;
    }
}
