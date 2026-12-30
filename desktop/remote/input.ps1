# Moves the mouse and types for the phone remote. Reads one command per line on stdin (see
# protocol.js): M x y | B button 1/0 | W dx dy | T base64(utf16) | K vk 1/0 | N (minimize)
# | P (print pointer) | C (is the pointer the text I-beam? prints C 1 or C 0)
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
