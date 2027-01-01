# Moves the mouse and types for the phone remote. Reads one command per line on stdin (see
# protocol.js): M x y | B button 1/0 | W dx dy | T base64(utf16) | K vk 1/0 | N (minimize)
# | P (print pointer) | C (is the pointer the text I-beam? prints C 1 or C 0)
# | Y x y (put the browser window showing YouTube in front and full screen, on the monitor holding pixel x,y;
# prints Y 1, or Y 0 to be asked again)
# Uses Windows' own SendInput, so there is nothing to compile or install.
$ErrorActionPreference = 'Stop'
Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;

public static class W95Input {
    [StructLayout(LayoutKind.Sequential)]
    struct MOUSEINPUT { public int dx, dy; public int mouseData; public uint dwFlags, time; public IntPtr extra; }
    [StructLayout(LayoutKind.Sequential)]
    struct KEYBDINPUT { public ushort wVk, wScan; public uint dwFlags, time; public IntPtr extra; }
    [StructLayout(LayoutKind.Explicit)]
    struct UNION { [FieldOffset(0)] public MOUSEINPUT mi; [FieldOffset(0)] public KEYBDINPUT ki; }
    [StructLayout(LayoutKind.Sequential)]
    struct INPUT { public uint type; public UNION u; }
    [StructLayout(LayoutKind.Sequential)]
    public struct POINT { public int x, y; }

    [StructLayout(LayoutKind.Sequential)]
    struct CURSORINFO { public int cbSize, flags; public IntPtr cursor; public POINT at; }
    [DllImport("user32.dll")] static extern bool GetCursorInfo(ref CURSORINFO info);
    [DllImport("user32.dll")] static extern IntPtr LoadCursor(IntPtr instance, IntPtr name);

    [DllImport("user32.dll", SetLastError = true)]
    static extern uint SendInput(uint n, INPUT[] inputs, int size);
    [DllImport("user32.dll")] public static extern bool GetCursorPos(out POINT p);
    [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
    [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
    [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll")] public static extern bool ShowWindowAsync(IntPtr window, int command);

    /// The pointer is the text I-beam, so it is over something you can type in.
    public static bool OverText() {
        CURSORINFO c = new CURSORINFO();
        c.cbSize = Marshal.SizeOf(typeof(CURSORINFO));
        return GetCursorInfo(ref c) && c.cursor == LoadCursor(IntPtr.Zero, (IntPtr)32513); // IDC_IBEAM
    }

    delegate bool Visit(IntPtr window, IntPtr extra);
    [DllImport("user32.dll")] static extern bool EnumWindows(Visit visit, IntPtr extra);
    [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr window);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetWindowText(IntPtr window, System.Text.StringBuilder text, int size);
    [DllImport("user32.dll")] static extern bool SetForegroundWindow(IntPtr window);
    [DllImport("user32.dll")] static extern bool IsIconic(IntPtr window);
    [DllImport("user32.dll")] static extern int GetWindowLong(IntPtr window, int index);
    [StructLayout(LayoutKind.Sequential)] struct RECT { public int left, top, right, bottom; }
    [StructLayout(LayoutKind.Sequential)] struct MONITORINFO { public int cbSize; public RECT monitor, work; public int flags; }
    [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr window, out RECT rect);
    [DllImport("user32.dll")] static extern IntPtr MonitorFromWindow(IntPtr window, int flags);
    [DllImport("user32.dll")] static extern bool GetMonitorInfo(IntPtr monitor, ref MONITORINFO info);

    /// The frontmost window whose title is a browser showing YouTube ("cats - YouTube - Helium").
    static IntPtr YouTubeWindow() {
        var title = new System.Text.RegularExpressions.Regex(@"(^|- |\) )YouTube( - | \u2014 |$)");
        IntPtr found = IntPtr.Zero;
        EnumWindows((window, extra) => {
            var text = new System.Text.StringBuilder(512);
            if (!IsWindowVisible(window) || GetWindowText(window, text, text.Capacity) == 0 || !title.IsMatch(text.ToString())) return true;
            found = window;
            return false;
        }, IntPtr.Zero);
        return found;
    }

    /// No title bar and the whole monitor: F11 again would undo it.
    static bool FullScreen(IntPtr window) {
        RECT r;
        MONITORINFO m = new MONITORINFO();
        m.cbSize = Marshal.SizeOf(typeof(MONITORINFO));
        if (!GetWindowRect(window, out r) || !GetMonitorInfo(MonitorFromWindow(window, 2), ref m)) return false;
        return (GetWindowLong(window, -16) & 0x00C00000) != 0x00C00000
            && r.left <= m.monitor.left && r.top <= m.monitor.top && r.right >= m.monitor.right && r.bottom >= m.monitor.bottom;
    }

    [DllImport("user32.dll")] static extern IntPtr MonitorFromPoint(POINT point, int flags);
    [DllImport("user32.dll")] static extern bool SetWindowPos(IntPtr window, IntPtr after, int x, int y, int width, int height, int flags);

    /// Puts the window on the monitor holding x,y. It has to leave full screen and maximized to move.
    static void MoveTo(IntPtr window, int x, int y) {
        POINT at = new POINT();
        at.x = x; at.y = y;
        IntPtr monitor = MonitorFromPoint(at, 2);
        if (MonitorFromWindow(window, 2) == monitor) return;
        MONITORINFO m = new MONITORINFO();
        m.cbSize = Marshal.SizeOf(typeof(MONITORINFO));
        if (!GetMonitorInfo(monitor, ref m)) return;
        if (FullScreen(window)) {
            Key(122, true); // F11
            Key(122, false);
            System.Threading.Thread.Sleep(500);
        }
        ShowWindowAsync(window, 9); // SW_RESTORE
        System.Threading.Thread.Sleep(300);
        SetWindowPos(window, IntPtr.Zero, m.work.left + 40, m.work.top + 40,
            m.work.right - m.work.left - 80, m.work.bottom - m.work.top - 80, 0x0004); // SWP_NOZORDER
        System.Threading.Thread.Sleep(300);
    }

    /// False while there's no such window yet, or Windows won't bring it forward.
    public static bool ShowYouTube(bool move, int x, int y) {
        IntPtr window = YouTubeWindow();
        if (window == IntPtr.Zero) return false;
        if (IsIconic(window)) ShowWindowAsync(window, 9); // SW_RESTORE
        if (GetForegroundWindow() != window) {
            // Windows only lets whoever last pressed a key move the focus: tap Alt, then ask.
            Key(18, true);
            SetForegroundWindow(window);
            Key(18, false);
            System.Threading.Thread.Sleep(150);
            if (GetForegroundWindow() != window) return false;
        }
        if (move) MoveTo(window, x, y);
        if (FullScreen(window)) return true;
        ShowWindowAsync(window, 3); // SW_MAXIMIZE, so leaving full screen leaves it maximized
        System.Threading.Thread.Sleep(300);
        Key(122, true); // F11
        Key(122, false);
        return true;
    }

    static bool Send(INPUT i) { return SendInput(1, new INPUT[] { i }, Marshal.SizeOf(typeof(INPUT))) == 1; }

    public static bool Mouse(uint flags, int dx, int dy, int data) {
        INPUT i = new INPUT();
        i.type = 0;
        i.u.mi.dx = dx; i.u.mi.dy = dy; i.u.mi.mouseData = data; i.u.mi.dwFlags = flags;
        return Send(i);
    }

    public static bool Key(ushort vk, bool down) {
        INPUT i = new INPUT();
        i.type = 1;
        uint flags = down ? 0u : 2u;
        // arrows, Home/End, Page keys, Insert, Delete and the Windows key are "extended" keys
        // So are the volume and media keys.
        if ((vk >= 33 && vk <= 40) || vk == 45 || vk == 46 || vk == 91 || (vk >= 173 && vk <= 179)) flags |= 1u;
        i.u.ki.wVk = vk; i.u.ki.dwFlags = flags;
        return Send(i);
    }

    public static void Text(string s) {
        foreach (char c in s) {
            if (c == '\n') { Key(13, true); Key(13, false); continue; }
            for (int up = 0; up < 2; up++) {
                INPUT i = new INPUT();
                i.type = 1;
                i.u.ki.wScan = c; i.u.ki.dwFlags = 4u | (up == 1 ? 2u : 0u); // KEYEVENTF_UNICODE
                Send(i);
            }
        }
    }
}
'@
[void][W95Input]::SetProcessDPIAware()

$down = @{ left = 0x0002; right = 0x0008; middle = 0x0020 }
$up = @{ left = 0x0004; right = 0x0010; middle = 0x0040 }

[Console]::Out.WriteLine('READY')
while ($null -ne ($line = [Console]::In.ReadLine())) {
    try {
        $a = $line.Split(' ')
        switch ($a[0]) {
            'M' { [void][W95Input]::Mouse(0xC001, [int]$a[1], [int]$a[2], 0) } # absolute, over all monitors
            'B' {
                $table = if ($a[2] -eq '1') { $down } else { $up }
                [void][W95Input]::Mouse([uint32]$table[$a[1]], 0, 0, 0)
            }
            'W' {
                if ([int]$a[2] -ne 0) { [void][W95Input]::Mouse(0x0800, 0, 0, [int]$a[2]) }
                if ([int]$a[1] -ne 0) { [void][W95Input]::Mouse(0x1000, 0, 0, [int]$a[1]) }
            }
            'T' { [W95Input]::Text([Text.Encoding]::Unicode.GetString([Convert]::FromBase64String($a[1]))) }
            'K' {
                $ok = [W95Input]::Key([uint16]$a[1], ($a[2] -eq '1'))
                if (-not $ok) { [Console]::Error.WriteLine('SendInput refused a key') }
            }
            'C' { [Console]::Out.WriteLine("C $([int][W95Input]::OverText())") }
            'Y' { [Console]::Out.WriteLine("Y $([int][W95Input]::ShowYouTube($a.Count -eq 3, [int]$a[1], [int]$a[2]))") }
            'N' { [void][W95Input]::ShowWindowAsync([W95Input]::GetForegroundWindow(), 6) } # SW_MINIMIZE
            'P' {
                $p = New-Object W95Input+POINT
                [void][W95Input]::GetCursorPos([ref]$p)
                [Console]::Out.WriteLine("P $($p.x) $($p.y)")
            }
        }
    } catch {
        [Console]::Error.WriteLine($_.Exception.Message)
    }
}
