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
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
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
    static class Looper {
        static int myLooper(){return 1;}
        static int getMainLooper(){return 1;}
    }
    static class Resources {
        String getResourceEntryName(int id) {
            return switch(id) {
                case 0x7f000001 -> "stat_sys_signal_3_dark";
                case 0x7f000002 -> "stat_sys_wifi_signal_2";
                case 0x7f000003 -> "stat_sys_signal_null";
                default -> throw new IllegalArgumentException();
            };
        }
    }
    static class View {
        Object mState;
        View(int id,int resource){mState=new MobileState(id,resource);}
        Resources getResources(){return new Resources();}
    }
    static class ViewGroup extends View {
        List<View> icons;
        ViewGroup(View... v){super(-1,0);icons=List.of(v);}
        int getChildCount(){return icons.size();}
        View getChildAt(int i){return icons.get(i);}
    }
    static class MobileState {
        int subId,strengthId;
        MobileState(int id,int res){subId=id;strengthId=res;}
    }
    static class Refl {
        static Object callByName(Object view,String method){return null;}
        $(Get-HostMethod Refl 'static Field field(Class<?> c, String name)')
        $(Get-HostMethod Refl 'static Object get(Field f, Object o)')
        $(Get-HostMethod Refl 'static int getInt(Field f, Object o, int def)')
    }
    static class TrioState {
        static final int C_IGNORE=-1,C_CLEAR=-2,C_WIFI_BASE=100;
        $(Get-HostMethod TrioState 'static int mobileResourceLevel(Resources res, int resId)')
        $(Get-HostMethod TrioState 'private static int computeCode(Resources res, int resId)')
        $(Get-HostMethod TrioState 'private static int parseLevel(String name)')
        $(Get-HostMethod TrioState 'private static boolean isResolvableId(int resId)')
    }
    static class TrioHooks {
        static boolean debugLog() { return false; }
        static String slotOf(View child){return "mobile";}
        static WeakReference<View> sStatusIconContainer = new WeakReference<>(null);
        $(Get-HostMethod TrioHooks 'static int nativeSignalLevel(int subscriptionId)')
    }
    static class TrioConfig {
        static final TrioAppearance normal = new TrioAppearance(), header = new TrioAppearance();
        static TrioAppearance appearance(){return normal;}
        static TrioAppearance appearance(boolean cc){return cc ? header : normal;}
    }
    static class TrioAppearance {
        boolean parallelSignal = true, glyph = true, shadeNative, type = true;
        boolean typeAnywhere(){return type;}
        boolean combinedSignal() { return true; }
    }
    static class TelephonyManager {
        static final int NETWORK_TYPE_UNKNOWN=0, NETWORK_TYPE_GPRS=1, NETWORK_TYPE_EDGE=2,
                NETWORK_TYPE_UMTS=3, NETWORK_TYPE_HSDPA=8, NETWORK_TYPE_HSUPA=9,
                NETWORK_TYPE_HSPA=10, NETWORK_TYPE_LTE=13, NETWORK_TYPE_HSPAP=15,
                NETWORK_TYPE_GSM=16, NETWORK_TYPE_TD_SCDMA=17, NETWORK_TYPE_NR=20;
        static boolean rejectType;
        int id;
        int getDataNetworkType() {
            if (rejectType) throw new SecurityException();
            return id == 12 ? NETWORK_TYPE_NR : NETWORK_TYPE_UNKNOWN;
        }
        int getVoiceNetworkType() { return NETWORK_TYPE_LTE; }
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
        static int data = 12;
        static int getDefaultDataSubscriptionId() { return data; }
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
    static boolean missingLevel, hasTypeSampler = true;
    static String sMobileType = "";
    static int levelOf(TelephonyManager tel) { return tel.id == 12 ? 4 : missingLevel ? -1 : 1; }
    $(Get-HostMethod TrioState 'private static String networkLabel(TelephonyManager sim)')
    $(Get-HostMethod TrioState 'static boolean needsTelephonyType()')
    $(Get-HostMethod TrioState 'static boolean setMobileType(String type)')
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
        TrioConfig.normal.parallelSignal = false;
        sMobileType = "5GA";
        sampleSims(c);
        if (!"5GA".equals(sMobileType) || sampledLabels) throw new AssertionError("keep native label");
        hasTypeSampler = false;
        sampleSims(c);
        if (!"5G".equals(sMobileType)) throw new AssertionError("MIUI without MobileTypeDrawable");
        SubscriptionManager.data = 93;
        sampleSims(c);
        if (!"4G".equals(sMobileType)) throw new AssertionError("follow data SIM");
        SubscriptionManager.data = -1;
        sampleSims(c);
        if (!sMobileType.isEmpty()) throw new AssertionError("ambiguous data SIM");
        SubscriptionManager.rejected = SubscriptionManager.fallback = false;
        sampleSims(c);
        if (!"5G".equals(sMobileType)) throw new AssertionError("sole SIM in second slot");
        TelephonyManager.rejectType = true;
        sampleSims(c);
        if (!sMobileType.isEmpty() || sSlotLevels[1]!=4)
            throw new AssertionError("unavailable network type clears stale label but keeps signal");
        TelephonyManager.rejectType = false;
        TrioConfig.normal.type = false;
        if (needsTelephonyType()) throw new AssertionError("no label requested");
        TrioConfig.normal.shadeNative = true;
        if (!needsTelephonyType()) throw new AssertionError("header label only");
        View first = new View(93,0x7f000001);
        ViewGroup row = new ViewGroup(new View(12,0x7f000003),first);
        TrioHooks.sStatusIconContainer = new WeakReference<>(row);
        SubscriptionManager.reversed = missingLevel = true;
        sampleSims(c);
        if (sSlotLevels[0]!=3 || sSlotLevels[1]!=4) throw new AssertionError("recover only unavailable SIM");
        if (TrioHooks.nativeSignalLevel(12)!=0 || TrioHooks.nativeSignalLevel(9)!=-1)
            throw new AssertionError("zero strength vs absent subscription");
        for (int bad : new int[]{0x7f000002,0x7f000004,0,0x501}) {
            first.mState = new MobileState(93,bad);
            sampleSims(c);
            if (sSlotLevels[0]!=-1) throw new AssertionError("unrelated icon or packed state");
        }
        System.out.println("PASS: host permissions, physical SIMs, native level recovery and legacy network labels");
    }
}
"@
$path = Join-Path $out 'HostPermissions.java'
[IO.File]::WriteAllText($path, $test, [Text.UTF8Encoding]::new($false))
& $java -Xmx64m $path
if ($LASTEXITCODE) { throw 'Host permission tests failed' }
