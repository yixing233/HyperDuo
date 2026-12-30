# Exercise the exact SystemUI permission gates without changing a phone's grants.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$src = Join-Path $root 'app/src/main/java/io/github/yixing233/hyperduo'
$out = Join-Path $root 'work/host-permissions'
New-Item -ItemType Directory -Force $out | Out-Null
$java = Join-Path $root '.tools/jdk/jdk-21.0.12.1+1/bin/java.exe'
if (!(Test-Path $java)) { $java = 'java' }

function Get-HostMethod($file, $signature) {
    $body = Get-Content -Raw -Encoding UTF8 (Join-Path $src "$file.java")
    $match = [regex]::Match($body, '(?s)' + [regex]::Escape($signature) + ' \{.*?\n    \}')
    if (!$match.Success) { throw "Missing production method: $signature" }
    $match.Value
}

$test = @"
import java.util.List;
import java.util.Set;
class HostPermissions {
    static class Manifest {
        static class permission {
            static final String READ_PHONE_STATE = "phone", ACCESS_NETWORK_STATE = "network";
        }
    }
    static class PackageManager { static final int PERMISSION_GRANTED = 0; }
    static class Context {
        static final String TELEPHONY_SUBSCRIPTION_SERVICE = "subs", TELEPHONY_SERVICE = "tel";
        Set<String> grants = Set.of();
        int queries;
        int checkSelfPermission(String name) { return grants.contains(name) ? 0 : -1; }
        Object getSystemService(String name) {
            queries++;
            return name.equals("subs") ? new SubscriptionManager() : new TelephonyManager();
        }
        <T> T getSystemService(Class<T> type) {
            queries++;
            return type.cast(new ConnectivityManager());
        }
    }
    static class ConnectivityManager {}
    static class TrioHooks { static boolean debugLog() { return false; } }
    static class TrioConfig {
        static TrioConfig appearance() { return new TrioConfig(); }
        boolean parallelSignal = true;
        boolean combinedSignal() { return true; }
    }
    static class TelephonyManager {
        int id;
        TelephonyManager createForSubscriptionId(int sub) {
            TelephonyManager sim = new TelephonyManager();
            sim.id = sub;
            return sim;
        }
    }
    record SubscriptionInfo(int slot, int id) {
        int getSubscriptionId() { return id; }
        int getSimSlotIndex() { return slot; }
    }
    static class SubscriptionManager {
        static boolean rejected, fallback, reversed;
        static int getDefaultDataSubscriptionId() { return 12; }
        List<SubscriptionInfo> getActiveSubscriptionInfoList() {
            if (rejected) throw new SecurityException();
            if (reversed) return List.of(new SubscriptionInfo(1, 12), new SubscriptionInfo(0, 93));
            return List.of(new SubscriptionInfo(1, 12));
        }
        SubscriptionInfo getActiveSubscriptionInfoForSimSlotIndex(int slot) {
            if (fallback) return new SubscriptionInfo(slot, slot == 0 ? 93 : 12);
            if (rejected) throw new SecurityException();
            return null;
        }
    }
    static final int SIM_SLOTS = 2;
    static int[] sSlotLevels = { 3, 2 };
    static int sDataSlot = 0;
    static boolean sampledLabels;
    static boolean needsHeaderLabels() { return false; }
    static String[] sSlotTypes;
    static void noteSims(String note) {}
    static int levelOf(TelephonyManager tel) { return tel.id == 12 ? 4 : 1; }
    static String networkLabel(TelephonyManager tel) { return tel.id == 12 ? "5G" : "4G"; }
    $(Get-HostMethod TrioState 'private static void sampleSims(Context context)')
    $(Get-HostMethod WifiPresence 'private static ConnectivityManager connectivityForHost(Context context)')

    public static void main(String[] args) {
        Context c = new Context();
        sampleSims(c);
        if (connectivityForHost(c) != null || c.queries != 0 || sDataSlot != 0 || sSlotLevels[0] != 3)
            throw new AssertionError("denied grants must skip services and retain prior readings");
        c.grants = Set.of("network");
        if (connectivityForHost(c) == null) throw new AssertionError("granted connectivity");
        for (String permission : List.of("phone", "android.permission.READ_PRIVILEGED_PHONE_STATE")) {
            c.grants = Set.of(permission);
            sSlotLevels = new int[]{3, 2};
            sDataSlot = 0;
            SubscriptionManager.rejected = true;
            sampleSims(c);
            if (sDataSlot != 0 || sSlotLevels[0] != 3) throw new AssertionError("service rejected");
            SubscriptionManager.rejected = false;
            sampleSims(c);
            if (sDataSlot != 1 || sSlotLevels[1] != 4 || sSlotLevels[0] != -1)
                throw new AssertionError("valid subscription with " + permission);
        }
        for (int i = 0; i < 3; i++) {
            SubscriptionManager.reversed = i == 0;
            SubscriptionManager.fallback = i != 0;
            SubscriptionManager.rejected = i == 2;
            sSlotLevels = new int[]{-1,-1};
            sampleSims(c);
            if (sDataSlot != 1 || sSlotLevels[0] != 1 || sSlotLevels[1] != 4
                    || !"4G".equals(sSlotTypes[0]) || !"5G".equals(sSlotTypes[1]))
                throw new AssertionError("physical slots, per-SIM labels and recovery " + i);
        }
        System.out.println("PASS: host permissions, SIM slot lookup, independent levels and labels");
    }
}
"@
$path = Join-Path $out 'HostPermissions.java'
[IO.File]::WriteAllText($path, $test, [Text.UTF8Encoding]::new($false))
& $java -Xmx64m $path
if ($LASTEXITCODE) { throw 'Host permission tests failed' }
