namespace VibeCodingBuddy;

internal static class Program
{
    [STAThread]
    private static void Main()
    {
        ApplicationConfiguration.Initialize();

        using var menu = new ContextMenuStrip();
        menu.Items.Add("退出", null, (_, _) => Application.ExitThread());

        using var tray = new NotifyIcon
        {
            Icon = SystemIcons.Application,
            Text = "Vibe Coding Buddy",
            ContextMenuStrip = menu,
            Visible = true
        };

        Application.Run();
    }
}
