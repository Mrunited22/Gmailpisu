namespace GmailpisuDesktop;

internal static class Program
{
    [STAThread]
    private static void Main()
    {
        using var mutex = new Mutex(true, "GmailpisuDesktop-single-instance", out bool isNew);
        if (!isNew)
        {
            MessageBox.Show("Gmailpisu Desktop sudah berjalan.", "Gmailpisu Desktop",
                MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }

        ApplicationConfiguration.Initialize();
        Application.ThreadException += (_, e) =>
            MessageBox.Show("Terjadi kesalahan:\n" + e.Exception.Message, "Gmailpisu Desktop",
                MessageBoxButtons.OK, MessageBoxIcon.Error);
        Application.Run(new MainForm());
    }
}
