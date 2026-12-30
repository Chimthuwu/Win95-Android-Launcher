# What is playing on this PC, each program's volume and the audio devices, for the phone's remote pad. One command per
# line on stdin (see protocol.js), names in base64(utf8):
#   Q                          prints "NP {json}": players, the current one, programs in the volume mixer,
#                              playback devices and the one in use
#   D id                       makes that device the default for playback
#   T toggle|next|prev|stop id  tells that player (or the current one, id "-")
#   T seek id ms                jumps that many milliseconds, back if negative
#   V app 0..100 | U app 1|0    that program's volume / mute. Never the master volume.
# Needs Windows PowerShell 5.1: the Windows media classes can't be reached from PowerShell 7.
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = New-Object Text.UTF8Encoding $false

Add-Type -TypeDefinition @'
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Runtime.InteropServices;

public static class W95Mixer {
    [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")] class Enumerator { }
    [Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IDeviceEnumerator {
        int EnumAudioEndpoints(int flow, int state, out IDevices devices);
        [PreserveSig] int GetDefaultAudioEndpoint(int flow, int role, out IDevice device);
    }
    [Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IDevice {
        int Activate(ref Guid iid, int context, IntPtr args, [MarshalAs(UnmanagedType.IUnknown)] out object made);
        int OpenPropertyStore(int access, out IProperties properties);
        int GetId([MarshalAs(UnmanagedType.LPWStr)] out string id);
    }
    [Guid("0BD7A1BE-7A1A-44DB-8397-CC5392387B5E"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IDevices {
        int GetCount(out int count);
        int Item(int index, out IDevice device);
    }
    [StructLayout(LayoutKind.Sequential)] struct Key { public Guid format; public int id; }
    [StructLayout(LayoutKind.Sequential)] struct Value { public ushort type, a, b, c; public IntPtr data, more; }
    [DllImport("ole32.dll")] static extern int PropVariantClear(ref Value value);
    [Guid("886D8EEB-8CF2-4446-8D02-CDBA1DBDCF99"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IProperties {
        int GetCount(out int count);
        int GetAt(int index, out Key key);
        int GetValue(ref Key key, out Value value);
    }
    [Guid("77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface ISessionManager {
        int GetAudioSessionControl(IntPtr a, int b, out IntPtr c);
        int GetSimpleAudioVolume(IntPtr a, int b, out IntPtr c);
        int GetSessionEnumerator(out ISessionList list);
    }
    [Guid("E2F5BB11-0570-40CA-ACDD-3AA01277DEE8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface ISessionList {
        int GetCount(out int count);
        int GetSession(int index, [MarshalAs(UnmanagedType.IUnknown)] out object session);
    }
    [Guid("BFB7FF88-7239-4FC9-8FA2-07C950BE9C6D"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface ISessionControl {
        int GetState(out int state);
        int GetDisplayName(out IntPtr name);
        int SetDisplayName(IntPtr name, IntPtr context);
        int GetIconPath(out IntPtr path);
        int SetIconPath(IntPtr path, IntPtr context);
        int GetGroupingParam(out Guid group);
        int SetGroupingParam(IntPtr group, IntPtr context);
        int RegisterAudioSessionNotification(IntPtr events);
        int UnregisterAudioSessionNotification(IntPtr events);
        int GetSessionIdentifier(out IntPtr id);
        int GetSessionInstanceIdentifier(out IntPtr id);
        [PreserveSig] int GetProcessId(out uint pid);
        [PreserveSig] int IsSystemSoundsSession();
    }
    [Guid("87CE5498-68D6-44E5-9215-6DA47EF883D8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IVolume {
        int SetMasterVolume(float level, ref Guid context);
        int GetMasterVolume(out float level);
        int SetMute([MarshalAs(UnmanagedType.Bool)] bool mute, ref Guid context);
        int GetMute([MarshalAs(UnmanagedType.Bool)] out bool mute);
    }

    // Windows has no public call for choosing the default device. This one is what its own Sound
    // panel uses, and what SoundSwitch and the like rely on.
    [ComImport, Guid("870AF99C-171D-4F9E-AF0D-E63DF40C2BC9")] class Policy { }
    [Guid("F8679F50-850A-41CF-9C72-430F290290C8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IPolicy {
        void Unused1(); void Unused2(); void Unused3(); void Unused4(); void Unused5();
        void Unused6(); void Unused7(); void Unused8(); void Unused9(); void Unused10();
        [PreserveSig] int SetDefaultEndpoint([MarshalAs(UnmanagedType.LPWStr)] string id, int role);
    }

    public class Output { public string id; public string name; }

    static string Name(IDevice device) {
        IProperties properties;
        device.OpenPropertyStore(0, out properties);
        Key friendly = new Key { format = new Guid("A45C254E-DF1C-4EFD-8020-67D146A850E0"), id = 14 };
        Value value;
        properties.GetValue(ref friendly, out value);
        string name = value.type == 31 ? Marshal.PtrToStringUni(value.data) : "";
        PropVariantClear(ref value);
        return name;
    }

    /// The playback devices that are plugged in and switched on.
    public static Output[] Outputs() {
        IDevices devices;
        ((IDeviceEnumerator)new Enumerator()).EnumAudioEndpoints(0, 1, out devices);
        int count;
        devices.GetCount(out count);
        List<Output> outputs = new List<Output>();
        for (int i = 0; i < count; i++) {
            IDevice device;
            devices.Item(i, out device);
            string id;
            device.GetId(out id);
            outputs.Add(new Output { id = id, name = Name(device) });
        }
        return outputs.ToArray();
    }

    public static string CurrentOutput() {
        IDevice device;
        if (((IDeviceEnumerator)new Enumerator()).GetDefaultAudioEndpoint(0, 1, out device) != 0) return null;
        string id;
        device.GetId(out id);
        return id;
    }

    /// Default device for sound, not for calls: a headset kept for calls stays that.
    public static void Use(string id) {
        IPolicy policy = (IPolicy)new Policy();
        for (int role = 0; role < 2; role++) Marshal.ThrowExceptionForHR(policy.SetDefaultEndpoint(id, role));
    }

    public class App { public string name; public string label; public int volume; public bool muted; }

    static readonly Dictionary<uint, string> labels = new Dictionary<uint, string>();

    /// The product's own name, which a file name may not give away: Helium is chrome.exe.
    static string Label(uint pid) {
        string label;
        if (labels.TryGetValue(pid, out label)) return label;
        try { label = Process.GetProcessById((int)pid).MainModule.FileVersionInfo.FileDescription; } catch { label = null; }
        return labels[pid] = string.IsNullOrWhiteSpace(label) ? null : label.Trim();
    }

    /// Calls [each] for every program sound on the default playback device.
    static void Walk(Action<string, uint, IVolume> each) {
        IDeviceEnumerator devices = (IDeviceEnumerator)new Enumerator();
        IDevice device;
        if (devices.GetDefaultAudioEndpoint(0, 1, out device) != 0) return; // nothing to play on
        Guid iid = typeof(ISessionManager).GUID;
        object made;
        device.Activate(ref iid, 23, IntPtr.Zero, out made);
        ISessionList list;
        ((ISessionManager)made).GetSessionEnumerator(out list);
        int count;
        list.GetCount(out count);
        for (int i = 0; i < count; i++) {
            object session;
            list.GetSession(i, out session);
            ISessionControl control = (ISessionControl)session;
            uint pid;
            if (control.IsSystemSoundsSession() == 0 || control.GetProcessId(out pid) != 0 || pid == 0) continue;
            string name;
            try { name = Process.GetProcessById((int)pid).ProcessName; } catch { continue; }
            each(name, pid, (IVolume)session);
        }
    }

    /// One entry per program, however many sounds it has open.
    public static App[] List() {
        SortedDictionary<string, App> apps = new SortedDictionary<string, App>(StringComparer.OrdinalIgnoreCase);
        Walk((name, pid, sound) => {
            if (apps.ContainsKey(name)) return;
            float level; bool muted;
            sound.GetMasterVolume(out level);
            sound.GetMute(out muted);
            apps[name] = new App { name = name, label = Label(pid), volume = (int)Math.Round(level * 100), muted = muted };
        });
        return new List<App>(apps.Values).ToArray();
    }

    public static void Volume(string app, int percent) {
        Guid none = Guid.Empty;
        Walk((name, pid, sound) => { if (string.Equals(name, app, StringComparison.OrdinalIgnoreCase)) sound.SetMasterVolume(percent / 100f, ref none); });
    }

    public static void Mute(string app, bool on) {
        Guid none = Guid.Empty;
        Walk((name, pid, sound) => { if (string.Equals(name, app, StringComparison.OrdinalIgnoreCase)) sound.SetMute(on, ref none); });
    }
}
'@

# Players (Windows 10 1809 and later). Without them the volume part still works.
$manager = $null
try {
    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    $asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
        $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
    } | Select-Object -First 1
    function Wait-Result($operation, [type]$type) {
        $task = $asTask.MakeGenericMethod($type).Invoke($null, @($operation))
        if (-not $task.Wait(2000)) { throw 'Windows did not answer' }
        $task.Result
    }
    $null = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType = WindowsRuntime]
    $null = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties, Windows.Media.Control, ContentType = WindowsRuntime]
    $manager = Wait-Result ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager])
} catch {
    [Console]::Error.WriteLine("no player information: $($_.Exception.Message)")
}

function Get-Player($session) {
    $title = ''; $artist = ''
    try {
        $media = Wait-Result ($session.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
        $title = [string]$media.Title; $artist = [string]$media.Artist
    } catch { }
    $playing = [string]$session.GetPlaybackInfo().PlaybackStatus -eq 'Playing'
    $line = $session.GetTimelineProperties()
    $length = ($line.EndTime - $line.StartTime).TotalMilliseconds
    $position = ($line.Position - $line.StartTime).TotalMilliseconds
    # Players report the position now and then; while playing, add the time since.
    if ($playing -and $length -gt 0) { $position += ([DateTimeOffset]::Now - $line.LastUpdatedTime).TotalMilliseconds }
    @{
        id = $session.SourceAppUserModelId; title = $title; artist = $artist; playing = $playing
        pos = [long][Math]::Max(0, [Math]::Min($position, $length)); dur = [long][Math]::Max(0, $length)
    }
}

function Find-Player($id) {
    if (-not $manager) { return $null }
    if ($id) { $manager.GetSessions() | Where-Object { $_.SourceAppUserModelId -eq $id } | Select-Object -First 1 }
    else { $manager.GetCurrentSession() }
}

function Read-Name($base64) { [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($base64)) }

while ($null -ne ($line = [Console]::In.ReadLine())) {
    try {
        $a = $line.Split(' ')
        switch ($a[0]) {
            'Q' {
                $players = @(); $current = $null
                if ($manager) {
                    foreach ($s in $manager.GetSessions()) { try { $players += Get-Player $s } catch { } }
                    $now = $manager.GetCurrentSession()
                    if ($now) { $current = $now.SourceAppUserModelId }
                }
                $info = @{ sessions = @($players); current = $current; apps = @([W95Mixer]::List())
                    devices = @([W95Mixer]::Outputs()); device = [W95Mixer]::CurrentOutput() }
                [Console]::Out.WriteLine('NP ' + (ConvertTo-Json $info -Depth 4 -Compress))
            }
            'T' {
                $id = if ($a[2] -ne '-') { Read-Name $a[2] } else { $null }
                $player = Find-Player $id
                if ($player) {
                    $operation = switch ($a[1]) {
                        'toggle' { $player.TryTogglePlayPauseAsync() }
                        'next' { $player.TrySkipNextAsync() }
                        'prev' { $player.TrySkipPreviousAsync() }
                        'stop' { $player.TryStopAsync() }
                        'seek' {
                            $line = $player.GetTimelineProperties()
                            $to = (Get-Player $player).pos + [long]$a[3]
                            $to = [Math]::Max(0, $to) + $line.StartTime.TotalMilliseconds
                            $player.TryChangePlaybackPositionAsync([long]($to * 10000)) # 100 ns units
                        }
                    }
                    [void](Wait-Result $operation ([bool]))
                }
            }
            'D' { [W95Mixer]::Use((Read-Name $a[1])) }
            'V' { [W95Mixer]::Volume((Read-Name $a[1]), [int]$a[2]) }
            'U' { [W95Mixer]::Mute((Read-Name $a[1]), ($a[2] -eq '1')) }
        }
    } catch {
        [Console]::Error.WriteLine($_.Exception.Message)
    }
}
