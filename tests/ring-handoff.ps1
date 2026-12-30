param([string]$SourceDirectory)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
if (!$SourceDirectory) { $SourceDirectory = Join-Path $root 'app/src/main/java/io/github/yixing233/hyperduo' }
$jdk = Join-Path $root '.tools/jdk/jdk-21.0.12.1+1/bin'
$javac = Join-Path $jdk 'javac.exe'; $java = Join-Path $jdk 'java.exe'
if (!(Test-Path $javac)) { $javac = 'javac'; $java = 'java' }
$out = Join-Path $root 'work/ring-handoff'
$classes = Join-Path $out 'classes'
$viewDir = Join-Path $out 'android/view'
New-Item -ItemType Directory -Force $classes, $viewDir | Out-Null
$hooks = [IO.File]::ReadAllText((Join-Path $SourceDirectory 'TrioHooks.java'))
$methods = @()
foreach ($signature in @('private static boolean inControlCenter(Object view)',
        'private static boolean nativeHeader(Object view)', 'private static List<String> slotsForRow(Object view)',
        'private static List<String> foldedSlots()', 'private static void hideIcon(final View icon)',
        'private static void blockIcons(Object bar)', 'private static void applyMeterText(List<View> meters)',
        'private static void syncKeyguardRows()', 'private static final class OwnershipFrame',
        'private static final class MeterChildren',
        'private static TrioState registerHost(View host)', 'private static TrioState stateFor(View host)',
        'private static void unregisterHost(View host)', 'private static void foldAndSettle(Object container)',
        'private static TrioAppearance.Ownership drawnBatteryParts(Object meter)',
        'private static void prepareNativeTypeRequest(View view, boolean visible, boolean suppress)',
        'private static TrioAppearance.Ownership ownership()',
        'private static TrioAppearance.Ownership ownership(Object meter)',
        'static void refreshOwnership()', 'static void applyClockVisibility()',
        'private static void applyOwnedMeterStyle(Object meter, TrioAppearance.Ownership owned)',
        'private static void settle(ViewGroup container)', 'private static void ensureFolded(Object container)',
        'private static void syncSlots(Object container)', 'private static void addSlots(Object container, List<String> slots)',
        'private static void requestLayout(Object container)',
        'private static void showIfHidden(Object view)', 'private static void hide(Object view)',
        'private static boolean markCollapsed(View child)', 'private static boolean unmarkCollapsed(View child)')) {
    $method = [regex]::Match($hooks, '(?s)' + [regex]::Escape($signature) + ' \{.*?\n    \}')
    if (!$method.Success) { throw "Missing production method: $signature" }
    $methods += $method.Value.Replace('private static', 'static').Replace('TrioHooks::refreshOwnership', 'HandoffHooks::refreshOwnership')
}
$methods += [regex]::Match($hooks, '(?s)private static final View.OnAttachStateChangeListener HOST_LIFETIME = .*?\n    \};').Value
$islandReaction = [regex]::Match($hooks, '(?s)private static void reactToIslandChange\(\) \{.*?\n    \}').Value
if (!$islandReaction.Contains('syncKeyguardRows();')) { throw 'Island ownership change must refresh lockscreen suppression' }
$probe = [IO.File]::ReadAllText((Join-Path $PSScriptRoot 'RingHandoffTest.java')).Replace('// PRODUCTION_METHODS', ($methods -join "`n"))
$probePath = Join-Path $out 'RingHandoffTest.java'
[IO.File]::WriteAllText($probePath, $probe)
$view = @'
package android.view;
import java.util.*;
public class View {
    public interface OnAttachStateChangeListener {
        void onViewAttachedToWindow(View v);
        void onViewDetachedFromWindow(View v);
    }
    public final List<OnAttachStateChangeListener> listeners = new ArrayList<>();
    public void addOnAttachStateChangeListener(OnAttachStateChangeListener l){listeners.add(l);}
    public void removeOnAttachStateChangeListener(OnAttachStateChangeListener l){listeners.remove(l);}
    public void detach(){for(var l : List.copyOf(listeners)) l.onViewDetachedFromWindow(this);}
    public static final int VISIBLE=0, INVISIBLE=4, GONE=8;
    int visibility=VISIBLE, width=20, height=20;
    public int layoutRequests;
    public View parent;
 public View getParent(){return parent;}
 public String slot;
    final List<Runnable> tasks=new ArrayList<>();
    public boolean post(Runnable r) { tasks.add(r); return true; }
    public void flush() { List<Runnable> pending=new ArrayList<>(tasks); tasks.clear(); for (Runnable r:pending) r.run(); }
    public void requestLayout() { layoutRequests++; }
    public int getVisibility() { return visibility; }
    public void setVisibility(int v) { visibility=v; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public void layout(int l,int t,int r,int b) { width=r-l; height=b-t; }
    public void setVisibleState(int s,boolean animate) {}
}
'@
$viewPath = Join-Path $viewDir 'View.java'
[IO.File]::WriteAllText($viewPath, $view)
$groupPath = Join-Path $viewDir 'ViewGroup.java'
[IO.File]::WriteAllText($groupPath, @'
package android.view;
import java.util.*;
public class ViewGroup extends View {
    public final List<View> children = new ArrayList<>();
    public int getChildCount() { return children.size(); }
    public View getChildAt(int index) { return children.get(index); }
}
'@)
$osDir = Join-Path $out 'android/os'
New-Item -ItemType Directory -Force $osDir | Out-Null
$looperPath = Join-Path $osDir 'Looper.java'
[IO.File]::WriteAllText($looperPath, @'
package android.os;
public final class Looper {
    private static final Looper MAIN = new Looper();
    public static boolean mainThread = true;
    public static Looper getMainLooper() { return MAIN; }
    public static Looper myLooper() { return mainThread ? MAIN : null; }
}
'@)
$handlerPath = Join-Path $osDir 'Handler.java'
[IO.File]::WriteAllText($handlerPath, @'
package android.os;
import java.util.*;
public final class Handler {
    private static final List<Runnable> tasks = new ArrayList<>();
    private static final List<Runnable> delayed = new ArrayList<>();
    public static long delay;
    public boolean postDelayed(Runnable r,long ms) { delay=ms; delayed.add(r); return true; }
    public void removeCallbacks(Runnable r) { delayed.removeIf(t -> t==r); }
    public static int timers() { return delayed.size(); }
    public static void fireTimer() { delayed.remove(0).run(); }
    public Handler(Looper looper) {}
    public boolean post(Runnable r) { tasks.add(r); return true; }
    public static int queued() { return tasks.size(); }
    public static void clear() { tasks.clear(); delayed.clear(); }
    public static void flush() {
        int remaining = 100;
        while (!tasks.isEmpty()) {
            if (--remaining == 0) throw new AssertionError("ownership sync loops");
            List<Runnable> pending = new ArrayList<>(tasks); tasks.clear();
            for (Runnable r : pending) r.run();
        }
    }
}
'@)
$sources = @('Prefs.java','TrioSettings.java','TrioAppearance.java','TrioGeometry.java','TrioZones.java','Refl.java') | ForEach-Object { Join-Path $SourceDirectory $_ }
$sources += @('android/content/SharedPreferences.java','android/os/Bundle.java') | ForEach-Object { Join-Path (Join-Path $PSScriptRoot 'shims') $_ }
$sources += @($probePath, $viewPath, $groupPath, $looperPath, $handlerPath)
$sources += Join-Path $SourceDirectory 'ClockTicker.java'
$clockShims = @{
    'android/os/Build.java' = 'package android.os; public class Build { public static class VERSION { public static int SDK_INT=37; } }'
    'android/content/Intent.java' = @'
package android.content;
public class Intent {
    public static final String ACTION_TIME_TICK="tick", ACTION_SCREEN_ON="wake",
        ACTION_USER_PRESENT="unlock", ACTION_TIME_CHANGED="time",
        ACTION_TIMEZONE_CHANGED="zone", ACTION_LOCALE_CHANGED="locale";
}
'@
    'android/content/IntentFilter.java' = @'
package android.content;
public class IntentFilter {
    final java.util.Set<String> actions=new java.util.HashSet<>();
    public IntentFilter(String action){ addAction(action); }
    public void addAction(String action){ actions.add(action); }
}
'@
    'android/content/BroadcastReceiver.java' = @'
package android.content;
public abstract class BroadcastReceiver { public abstract void onReceive(Context c, Intent i); }
'@
    'android/content/Context.java' = @'
package android.content;
public class Context {
    public static final int RECEIVER_NOT_EXPORTED=4;
    public int registrations;
    public String time;
    BroadcastReceiver receiver;
    IntentFilter filter;
    public Context getApplicationContext(){ return this; }
    public Intent registerReceiver(BroadcastReceiver r,IntentFilter f,int flags){
        if(flags!=RECEIVER_NOT_EXPORTED) throw new AssertionError("unexpected receiver flags");
        return registerReceiver(r,f);
    }
    public Intent registerReceiver(BroadcastReceiver r,IntentFilter f){
        receiver=r; filter=f; registrations++; return null;
    }
    public void send(String action,String current){
        time=current;
        if(filter.actions.contains(action)) receiver.onReceive(this,new Intent());
    }
}
'@
    'android/text/format/DateFormat.java' = @'
package android.text.format;
import android.content.Context;
public class DateFormat {
    public static java.text.DateFormat getTimeFormat(Context c){
        if(c.time==null) throw new IllegalStateException("time format not ready");
        return new java.text.SimpleDateFormat("'"+c.time+"'");
    }
}
'@
}
foreach ($entry in $clockShims.GetEnumerator()) {
    $file = Join-Path $out $entry.Key
    New-Item -ItemType Directory -Force (Split-Path -Parent $file) | Out-Null
    [IO.File]::WriteAllText($file, $entry.Value)
    $sources += $file
}
& $javac -nowarn -encoding UTF-8 -d $classes $sources
if ($LASTEXITCODE) { throw 'Handoff test compilation failed' }
& $java -cp $classes io.github.yixing233.hyperduo.RingHandoffTest
if ($LASTEXITCODE) { throw 'Handoff tests failed' }
