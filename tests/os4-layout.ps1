param([string]$SourceDirectory)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$trio=Join-Path $root 'app/src/main/java/io/github/yixing233/hyperduo'
if($SourceDirectory){$trio=$SourceDirectory}
$jdk=Join-Path $root '.tools/jdk/jdk-21.0.12.1+1/bin'
$src=Join-Path $root 'work/os4-layout/src'
$out=Join-Path $root 'work/os4-layout/classes'
$files=[Collections.Generic.List[string]]::new()
function Write-Source($name,$body){
    $path=Join-Path $src $name
    New-Item -ItemType Directory -Force (Split-Path $path -Parent) | Out-Null
    [IO.File]::WriteAllText($path,$body,[Text.UTF8Encoding]::new($false))
    $files.Add($path)
}
New-Item -ItemType Directory -Force $out | Out-Null
$hooks=[IO.File]::ReadAllText((Join-Path $trio 'TrioHooks.java'))
$methods=@(
    'static View readingFrame(View host)',
    'private static boolean hasReadingFrame(View host)',
    'private static void layoutOutRingStrip(ViewGroup container, View anchor)',
    'private static OutRingLayout.Plan outRingPlan(ViewGroup container, View icons)',
    'private static float stripInset(ViewGroup row, TrioAppearance a, int[] order, int[] widths,',
    'private static void correctNativeRow(ViewGroup icons)',
    'private static final class MeterOffset implements ViewTreeObserver.OnPreDrawListener',
    'private static void requestOutRingReserve(final ViewGroup container)',
    'private static int outRingSlotWidth(View view)',
    'private static int islandBoundaryPx(View iconContainer)',
    'private static View iconContainerIn(View batteryContainer)',
    'private static void reserveOutTypeSpace(ViewGroup batteryContainer, int reserve)',
    'private static void releaseOutTypeSpace(View batteryContainer)',
    'private static void reserveOutRingStrip(ViewGroup container)',
    # The arrangement: which view is in which slot, and which slot is sacrificed first.
    # Spliced alongside the plan because they are the same decision - the plan's arrays are
    # indexed from the battery outwards, so it is these three that decide what index 0 means.
    'private static View[] outRingViews(ViewGroup container)',
    'private static int[] slotOrder(TrioAppearance a)',
    'private static View slotView(int slot, View signal, View perf, View type)',
    'private static int[] outRingDropOrder(TrioAppearance a)',
    'private static int outGapFor(int slot, ViewGroup container, int labelInward)'
) | ForEach-Object {
    $m=[regex]::Match($hooks,'(?s)'+[regex]::Escape($_)+'[^{}]* \{.*?\n    \}')
    if(!$m.Success){throw "Production method missing: $_"}
    $m.Value
}
foreach($name in @('OutRingLayout.java','NativeRowGuard.java','Refl.java','ShadeGeometry.java')){
    Write-Source "io/github/yixing233/hyperduo/$name" ([IO.File]::ReadAllText((Join-Path $trio $name)))
}
# The order ids and their codec come from the real Prefs, so the harness cannot disagree
# with the app about what a slot number means.
Write-Source 'io/github/yixing233/hyperduo/Prefs.java' @'
package io.github.yixing233.hyperduo;
final class Prefs {
 static final int OUT_SLOT_SIGNAL=1, OUT_SLOT_READOUTS=2, OUT_SLOT_TYPE=3;
 static final int[] OUT_PRIORITY={ OUT_SLOT_SIGNAL, OUT_SLOT_READOUTS, OUT_SLOT_TYPE };
 static final int[] OUT_DEFAULT_ORDER={ OUT_SLOT_SIGNAL, OUT_SLOT_READOUTS, OUT_SLOT_TYPE };
 static int outOrderIndex(int[] order,int slot){
  for(int i=0;i<order.length;i++) if(order[i]==slot) return i;
  return order.length;
 }
}
'@
Write-Source 'android/view/ViewParent.java' @'
package android.view;
public interface ViewParent {}
'@
Write-Source 'android/graphics/Matrix.java' @'
package android.graphics;
public class Matrix {
 public float x;
 public Matrix(){}
 public Matrix(Matrix other){set(other);}
 public void set(Matrix other){x=other.x;}
 public void setTranslate(float dx,float dy){x=dx;}
 public void postTranslate(float dx,float dy){x+=dx;}
}
'@
Write-Source 'android/view/View.java' @'
package android.view;
import android.graphics.Matrix;
public class View {
 Matrix animation;
 public Matrix getAnimationMatrix(){return animation;}
 public void setAnimationMatrix(Matrix m){animation=m==null?null:new Matrix(m);}
 public float animX(){return animation==null?0:animation.x;}
 public View getResources(){return this;} public View getDisplayMetrics(){return this;}
 public float density=2.5f;
 public int widthPixels=1200;
 public void getLocationOnScreen(int[] xy){
  float x=0,y=0;
  for(View v=this;v!=null;v=v.parent instanceof View?(View)v.parent:null){x+=v.l+v.tx;y+=v.t+v.ty;}
  xy[0]=Math.round(x);xy[1]=Math.round(y);
 }
 public static final int VISIBLE=0,GONE=8,LAYOUT_DIRECTION_RTL=1;
 public int l,t,r,b,mw,mh,visibility=VISIBLE,dir,pl,pt,pr,pb,paddingWrites;
 public float alpha=1,sx=1,sy=1,px,py,tx;
 public float ty;
 public ViewParent parent;
 public ViewParent getParent(){return parent;}
 public void setTranslationY(float v){ty=v;}
 public ViewTreeObserver tree=new ViewTreeObserver();
 public ViewTreeObserver getViewTreeObserver(){return tree;}
 public boolean isAttachedToWindow(){return true;}
 public float getTranslationX(){return tx;} public float getTranslationY(){return ty;}
 public float getAlpha(){return alpha;}
 public final java.util.Queue<Runnable> posted=new java.util.ArrayDeque<>();
 public boolean post(Runnable runnable){posted.add(runnable);return true;}
 public int getVisibility(){return visibility;}public int getLayoutDirection(){return dir;}
 public int getMeasuredWidth(){return mw;}public int getMeasuredHeight(){return mh;}
 public int getWidth(){return r-l;}public int getHeight(){return b-t;}
 public int getLeft(){return l;}public int getRight(){return r;}public int getTop(){return t;}
 public int getPaddingLeft(){return pl;}public int getPaddingRight(){return pr;}
 public int getPaddingTop(){return pt;}public int getPaddingBottom(){return pb;}
 public void setPadding(int a,int c,int d,int e){pl=a;pt=c;pr=d;pb=e;paddingWrites++;}
 public void layout(int a,int c,int d,int e){l=a;t=c;r=d;b=e;}
 public void setAlpha(float v){alpha=v;}public void setScaleX(float v){sx=v;}
 public void setScaleY(float v){sy=v;}public void setPivotX(float v){px=v;}
 public void setPivotY(float v){py=v;}public void setTranslationX(float v){tx=v;}
 public float visualLeft(){return l+tx+px*(1-sx);}
 public float visualRight(){return visualLeft()+getWidth()*sx;}
}
'@
Write-Source 'android/view/ViewTreeObserver.java' @'
package android.view;
public class ViewTreeObserver {
 public interface OnPreDrawListener {boolean onPreDraw();}
 public OnPreDrawListener listener;
 public boolean isAlive(){return true;}
 public void addOnPreDrawListener(OnPreDrawListener l){listener=l;}
 public void removeOnPreDrawListener(OnPreDrawListener l){if(listener==l)listener=null;}
}
'@
Write-Source 'android/view/ViewGroup.java' @'
package android.view;
public class ViewGroup extends View implements ViewParent {
 public View mStatusIcon;
 public View[] children={};
 public int getChildCount(){return children.length;}
 public View getChildAt(int index){return children[index];}
}
'@
Write-Source 'io/github/yixing233/hyperduo/TrioHooks.java' @"
package io.github.yixing233.hyperduo;
import android.view.*;
import java.lang.ref.WeakReference;
import java.lang.reflect.*;
import java.util.*;
final class TrioHooks {
 static final int LOG_INFO=1;
 static final Map<View,int[]> OUT_PAD_SAVED=new WeakHashMap<>();
 static final Map<View,Boolean> OUT_RESERVE_PENDING=new WeakHashMap<>();
 static final Field sStatusIconField=Refl.field(ViewGroup.class,"mStatusIcon");
 static final Class<?> sIconContainerClass=Os4LayoutTest.Icons.class;
 static void testLegacyRow(){
  ViewGroup row=new ViewGroup();
  View icons=new Os4LayoutTest.Icons();
  row.children=new View[]{new View(),icons};
  Os4LayoutTest.ok("legacy direct icon sibling",iconContainerIn(row)==icons);
  row.children=new View[]{icons,new Os4LayoutTest.Icons()};
  Os4LayoutTest.ok("ambiguous siblings are skipped",iconContainerIn(row)==null);
  row.mStatusIcon=icons;
  Os4LayoutTest.ok("declared field has priority",iconContainerIn(row)==icons);
  row.mStatusIcon=null;
  ViewGroup wrapper=new ViewGroup();
  wrapper.children=row.children;row.children=new View[]{wrapper};
  Os4LayoutTest.ok("do not borrow another header",iconContainerIn(row)==null);
 }
 static class OutSignalView extends View {}
 static class OutTypeLabel extends View {}
 static class PerfLabel extends View {int stable;String getText(){return "1.4W";}}
 static class Row extends ViewGroup {OutSignalView signal;PerfLabel perf;OutTypeLabel type;View meter=new View();}
 static OutSignalView findOutSignal(ViewGroup row){return ((Row)row).signal;}
 static PerfLabel findPerfLabel(ViewGroup row){return ((Row)row).perf;}
 static OutTypeLabel findOutTypeLabel(ViewGroup row){return ((Row)row).type;}
 static View hostIn(ViewGroup row){return ((Row)row).meter;}
 static float ringSpan(View host, TrioAppearance a){return host.getHeight();}
 static View meterIn(View host,ViewGroup row){return ((Row)row).meter;}
 static int leftMargin=7,rightMargin=5;
 static boolean islandHideBattery(){return false;}
 static boolean nativeHeader(Object v){return v instanceof View && ((View)v).parent instanceof BatteryImages;}
 static final class BatteryImages extends ViewGroup {}
 static final class MiuiHollowBatteryMeterIconView extends View {}
 static void testColdHeader(){
  BatteryImages images=new BatteryImages();
  View primary=new View(),hollow=new MiuiHollowBatteryMeterIconView(),bolt=new View();
  images.children=new View[]{primary,bolt,hollow};
  primary.parent=hollow.parent=bolt.parent=images;
  primary.visibility=View.GONE;
  bolt.layout(0,0,24,134);
  Os4LayoutTest.ok("charging bolt cannot supply battery bounds",!hasReadingFrame(primary));
  hollow.layout(0,37,84,97);
  Os4LayoutTest.ok("cold native header has reading bounds",hasReadingFrame(primary) && readingFrame(primary)==hollow);
  Os4LayoutTest.ok("primary remains hidden",primary.getVisibility()==View.GONE && primary.getWidth()==0);
  primary.layout(0,37,84,97);
  Os4LayoutTest.ok("stale primary bounds after style switch",readingFrame(primary)==hollow);
  primary.visibility=View.VISIBLE;
  Os4LayoutTest.ok("normal style owns reading bounds",readingFrame(primary)==primary);
 }
 static int[] outLabelMargins(View row){return new int[]{leftMargin,rightMargin};}
 static int outSignalMargin(View row){return 3;}
 static int perfWidth(PerfLabel perf,String text){return perf.stable;}
 static void log(int level,String text){}static boolean debugLog(){return false;}
 $($methods -join "`n")
 static void reserve(Row row){reserveOutRingStrip(row);}
 static void layout(Row row){layoutOutRingStrip(row,row.meter);}
 static void guard(ViewGroup icons){correctNativeRow(icons);}
 static void testMeter(Row row) {
  View meter=row.meter;
  meter.parent=row;
  TrioConfig.current.glyphDx=-8;
  meter.tx=1;meter.ty=2;
  MeterOffset offset=new MeterOffset(meter);
  offset.apply(-10,8);
  layout(row);
  float shifted=row.type.visualLeft();
  meter.tx=0;layout(row);
  Os4LayoutTest.near("width change resets native X",row.type.visualLeft(),shifted+9);
  meter.tree.listener.onPreDraw();
  Os4LayoutTest.near("first corrected frame restores X",meter.tx,-9);
  Os4LayoutTest.near("first corrected frame keeps Y",meter.ty,10);
  Os4LayoutTest.near("label follows corrected meter",row.type.visualLeft(),shifted);
  offset.release();
  Os4LayoutTest.near("release restores original X",meter.tx,1);
  Os4LayoutTest.near("release restores original Y",meter.ty,2);
  Os4LayoutTest.ok("release unregisters offset observer",meter.tree.listener==null);
 }
}
"@
# The arrangement the spliced methods read. Set by each case through Row.appearance, so a
# test can ask for any order without re-splicing the production code.
Write-Source 'io/github/yixing233/hyperduo/TrioConfig.java' @'
package io.github.yixing233.hyperduo;
final class TrioConfig {
 static TrioAppearance current;
 static TrioAppearance appearance(){ return current; }
}
'@
Write-Source 'io/github/yixing233/hyperduo/TrioAppearance.java' @'
package io.github.yixing233.hyperduo;
final class TrioAppearance {
 final int[] outOrder;
 int glyphDx, perfMargin=2;
 boolean glyph=true,capsule;
 float zoom=1f;
 float glyphFit(){return zoom;}
 TrioAppearance(int[] order){ outOrder=order; }
}
'@
$morph=[IO.File]::ReadAllText((Join-Path $trio 'ShadeMorph.java'))
$motionMethods=@('static void align(View source)','private static final class StripMotion','private void placeRow()') | ForEach-Object {
    $m=[regex]::Match($morph,'(?s)'+[regex]::Escape($_)+'[^{}]* \{.*?\n    \}')
    if(!$m.Success){throw "Missing transition method: $_"}
    $m.Value
}
Write-Source 'io/github/yixing233/hyperduo/ShadeMorph.java' @"
package io.github.yixing233.hyperduo;
import android.view.*;
import android.graphics.Matrix;
import static io.github.yixing233.hyperduo.ShadeGeometry.*;
import static io.github.yixing233.hyperduo.Os4LayoutTest.*;
final class ShadeMorph {
 static final class ControlCenterFakeStatusIcons extends ViewGroup {}
 static final class ControlCenterStatusBarIcon extends ViewGroup {}
 static final java.util.List<ShadeMorph> rows=new java.util.ArrayList<>();
 static float position,target;
 final TrioAppearance a=new TrioAppearance(Prefs.OUT_DEFAULT_ORDER);
 final ViewGroup row=new ViewGroup(),meter=new ViewGroup();
 final View icon=new View();
 final View signal=new View(),perf=new View();
 final StripMotion strip;
 View panel;
 float rowX,readoutOffset,restRight,startRight,endRight;
 ShadeMorph(ViewGroup root,float offset){
  root.tx=offset;
  row.parent=root;
  meter.parent=row;
  row.children=new View[]{meter,signal,perf};
  Matrix base=new Matrix();
  base.setTranslate(7,0);perf.setAnimationMatrix(base);
  strip=new StripMotion(row,meter);
  ViewGroup wrapper=new ViewGroup();
  wrapper.parent=meter;
  icon.parent=wrapper;
  icon.layout(966,37,1050,97);
  rows.add(this);
 }
 $($motionMethods -join "`n")
 static void test(){
  View source=new View();
  source.layout(984,0,1100,60);
  ShadeMorph fake=new ShadeMorph(new ControlCenterFakeStatusIcons(),98);
  ShadeMorph real=new ShadeMorph(new ControlCenterStatusBarIcon(),50);
  for(float travel:new float[]{75,31}){
   fake.readoutOffset=real.readoutOffset=travel;
   align(source);
   float previous=Float.POSITIVE_INFINITY;
   for(int frame=0;frame<=100;frame++){
    position=target=frame/100f;
    float dx=50*(1-position);
    real.panel.tx=dx;fake.panel.tx=dx+48;
    for(ShadeMorph m:rows){
     m.placeRow();
     near("battery follows common edge",m.panel.tx+m.row.tx+m.meter.tx,dx);
     near("both readings retain their baseline",m.row.ty,0);
    }
    float x=real.panel.tx+real.row.tx+real.signal.animX();
    near("no double image in header crossfade",fake.panel.tx+fake.row.tx+fake.signal.animX(),x);
    ok("readout moves continuously toward expanded position",x<=previous+.001f && (frame==0 || previous-x<3));
    if(frame==0)near("start at status bar readout",x,50+travel);
    if(frame==100)near("end at system readout",x,0);
    previous=x;
   }
   real.panel.tx=50;fake.panel.tx=98;
   real.row.tx=fake.row.tx=0;
  }
  // At 91% on the Xiaomi 14 the 84px native slot becomes a 116px capsule.
  // Trace the outside stroke against the last signal bar, including reversals.
  near("ring retains native gap",stripOffset(84,84,54,0,false),0);
  near("capsule overhang",stripOffset(84,116,104,0,false),-26);
  for(boolean rtl:new boolean[]{false,true})for(int width:new int[]{84,116,146,204,236})
  for(int dx:new int[]{-18,0,18}){
   float ink=width*.91f;
   float travel=stripOffset(84,width,ink,dx,rtl);
   for(int frame=0;frame<=112;frame++){
    position=target=(frame<=56?frame:112-frame)/100f;
    float t=outlineProgress(position);
    float center=mix(84-width*.5f+dx,84*.476f,t);
    float radius=mix(ink,84*.75f+1.4f,t)*.5f;
    for(ShadeMorph m:rows){
     m.readoutOffset=travel;
     m.placeRow();
     float shift=m.signal.animX();
     float gap=rtl ? 84+shift-(center+radius) : center-radius-shift;
     ok("outside signal clears painted edge through reversal",gap>=-.002f);
     near("meter stays in overlay bounds",m.meter.tx+m.meter.animX(),0);
     near("readings follow the signal with original transform",m.perf.animX(),shift+7);
     if(frame==56)ok("native signal matrix restored",m.signal.getAnimationMatrix()==null);
    }
   }
  }
  for(ShadeMorph m:rows){
   m.strip.move(-162);
   m.strip.move(0);
   near("cancel restores native reading transform",m.perf.animX(),7);
   ok("cancel releases signal transform",m.signal.getAnimationMatrix()==null);
  }
  rows.clear();
 }
}
"@
Write-Source 'io/github/yixing233/hyperduo/Os4LayoutTest.java' @'
package io.github.yixing233.hyperduo;
import android.view.*;
public class Os4LayoutTest {
 static int checks;
 static void ok(String label,boolean b){if(!b)throw new AssertionError(label);checks++;}
 static void near(String label,float a,float b){ok(label+" got="+a+" want="+b,Math.abs(a-b)<0.002f);}
 public static class Monitor {int width;boolean blocked;public int getIslandWidth(){return width;}public boolean getBlocked(){return blocked;}}
 public static class Icons extends ViewGroup {public Monitor _islandMonitor=new Monitor();}
 static TrioHooks.Row row(){
  TrioConfig.current=new TrioAppearance(Prefs.OUT_DEFAULT_ORDER);
  TrioHooks.Row row=new TrioHooks.Row();row.layout(0,0,230,40);
  Icons icons=new Icons();icons.layout(0,0,200,40);icons.setPadding(2,0,4,0);row.mStatusIcon=icons;
  row.meter.layout(200,0,230,40);
  row.signal=new TrioHooks.OutSignalView();row.signal.mw=20;row.signal.mh=20;
  row.perf=new TrioHooks.PerfLabel();row.perf.mw=30;row.perf.mh=20;row.perf.stable=40;
  row.type=new TrioHooks.OutTypeLabel();row.type.mw=30;row.type.mh=20;
  TrioHooks.reserve(row);TrioHooks.layout(row);return row;
 }
 static View[] views(TrioHooks.Row r){return new View[]{r.signal,r.perf,r.type};}
 static void bounded(TrioHooks.Row r,float floor){
  Icons icons=(Icons)r.mStatusIcon;
  for(View v:views(r))if(v.alpha>0){
   ok("inside row",v.visualLeft()>=-0.002f && v.visualRight()<=icons.getWidth()+0.002f);
   if(r.dir==0)ok("outside island",v.visualLeft()>=floor-0.002f);
   else ok("mirrored outside island",v.visualRight()<=icons.getWidth()-floor+0.002f);
   near("uniform scale",v.sx,v.sy);
  }
  View[] v=views(r);
  View previous=null;
  for(View child:v)if(child.alpha>0 && child.visibility==View.VISIBLE){
   if(previous!=null){
    if(r.dir==0)ok("no pair overlap",child.visualRight()<=previous.visualLeft()+0.002f);
    else ok("no RTL pair overlap",child.visualLeft()>=previous.visualRight()-0.002f);
   }
   previous=child;
  }
 }
 public static void main(String[] args){
  TrioHooks.testLegacyRow();
  TrioHooks.testColdHeader();
  ShadeMorph.test();
  TrioHooks.testMeter(row());
  for(int dir=0;dir<2;dir++){
   TrioHooks.Row test=row();
   test.mStatusIcon.dir=test.dir=dir;
   test.type.visibility=test.signal.visibility=View.GONE;
   TrioConfig.current.capsule=true;
   test.mStatusIcon.layout(0,0,279,40);
   test.meter.layout(283,0,491,40);
   TrioHooks.reserve(test);TrioHooks.layout(test);
   float target=test.perf.visualLeft();
   int pad=dir==0?test.mStatusIcon.pr:test.mStatusIcon.pl;
   for(int delta:new int[]{80,74,10,-80,0}){
    test.meter.tx=delta;
    TrioHooks.reserve(test);TrioHooks.layout(test);
    near("animated resize preserves final readout position",test.perf.visualLeft(),target);
    near("animated resize keeps native clearance",dir==0?test.mStatusIcon.pr:test.mStatusIcon.pl,pad);
   }
  }
  for(int dir=0;dir<2;dir++){
   TrioHooks.Row test=row();Icons nativeRow=(Icons)test.mStatusIcon;
   nativeRow.dir=test.dir=dir;
   View speed=new View(),dnd=new View();
   nativeRow.children=new View[]{speed,dnd};
   dnd.layout(dir==0?175:0,0,dir==0?200:25,20);
   speed.layout(dir==0?80:70,0,dir==0?130:120,20);speed.alpha=0.65f;
   TrioHooks.reserve(test);
   int pad=dir==0?nativeRow.pr:nativeRow.pl;
   for(int i=0;i<4;i++){
    TrioHooks.guard(nativeRow);
    near("ignored padding corrected exactly once",nativeRow.tx,dir==0?-pad:pad);
    near("overflow fades without relayout",speed.alpha,0);
    near("visible neighbour retained",dnd.alpha,1);
   }
   // Firmware updates its own child positions. The fallback must give them back.
   dnd.tx=speed.tx=dir==0?-pad:pad;
   speed.layout(dir==0?130:30,0,dir==0?170:70,20);
   ok("animated correction follows draw without another layout",nativeRow.tree.listener.onPreDraw());
   ok("settled row has no ongoing callbacks",nativeRow.tree.listener==null);
   near("native padding honoured",nativeRow.tx,0);
   near("original alpha restored",speed.alpha,0.65f);
   // A 4dp overshoot can reach the speed label even when the resting island cannot.
   nativeRow._islandMonitor.width=130-pad-8;
   TrioHooks.guard(nativeRow);
   near("icon within island spring range clears",speed.alpha,0);
   near("neighbour outside spring range stays visible",dnd.alpha,1);
   near("native translation stays intact",nativeRow.tx,0);
   nativeRow._islandMonitor.width=0;TrioHooks.guard(nativeRow);
   near("island release restores the speed label",speed.alpha,0.65f);
   dnd.tx=speed.tx=0;TrioHooks.guard(nativeRow);
   for(View view:views(test))view.visibility=View.GONE;
   TrioHooks.reserve(test);near("last slot returns native translation",nativeRow.tx,0);
   ok("no correction retained after release",nativeRow.tree.listener==null);
  }
  {
   TrioHooks.Row test=row();test.signal.visibility=test.type.visibility=View.GONE;
   test.meter.layout(200,0,256,40);
   TrioConfig.current.perfMargin=0;
   TrioHooks.reserve(test);TrioHooks.layout(test);
   near("gap starts at painted edge",test.perf.visualRight(),204);
   TrioConfig.current.perfMargin=8;
   TrioHooks.reserve(test);TrioHooks.layout(test);
   near("readout gap is in dp",test.perf.visualRight(),184);
   TrioConfig.current.glyphDx=-7;TrioConfig.current.zoom=1.125f;
   test.meter.layout(200,0,256,45);
   test.meter.tx=-8.75f;test.meter.ty=6.25f;
   TrioHooks.reserve(test);TrioHooks.layout(test);
   near("offset and growth move reading",test.perf.visualRight(),172.75f);
   near("offset moves reading vertically",test.perf.t,19);
   near("reserve rounds outward",test.mStatusIcon.pr,68);
  }
  for(int dir=0;dir<2;dir++)for(int[] order:new int[][]{{3,2,1},{1,3,2},{1,2,3}}){
   TrioHooks.Row test=row();test.dir=test.mStatusIcon.dir=dir;
   TrioConfig.current=new TrioAppearance(order);
   TrioHooks.reserve(test);TrioHooks.layout(test);
   float x0=test.type.visualLeft(),perf0=test.perf.visualLeft();
   int pad=dir==0?test.mStatusIcon.pr:test.mStatusIcon.pl;
   for(int side=0;side<2;side++){
    TrioHooks.leftMargin=7+(side==0?12:0);TrioHooks.rightMargin=5+(side==1?12:0);
    TrioHooks.reserve(test);TrioHooks.layout(test);
    int delta=dir==0?-12:12;
    near("only the inward margin moves the label",test.type.visualLeft(),x0+(side==dir?0:delta));
    near("one margin reserved once",dir==0?test.mStatusIcon.pr:test.mStatusIcon.pl,pad+12);
    near("readout moves only outside the type",test.perf.visualLeft(),perf0+(order[2]==3?0:delta));
   }
   test.type.visibility=View.GONE;TrioHooks.reserve(test);TrioHooks.layout(test);
   float hidden=test.perf.visualLeft();
   TrioHooks.leftMargin=7;TrioHooks.rightMargin=5;TrioHooks.reserve(test);TrioHooks.layout(test);
   near("hidden label has no influence on readout",test.perf.visualLeft(),hidden);
  }
  TrioHooks.Row r=row();Icons icons=(Icons)r.mStatusIcon;
  near("signal",r.signal.visualLeft(),173);near("perf in stable slot",r.perf.visualRight(),168);
  near("type",r.type.visualLeft(),93);near("reserve uses same slots",icons.pr,114);
  float x=r.type.visualLeft();r.perf.mw=20;TrioHooks.layout(r);
  near("live performance digits never move type",r.type.visualLeft(),x);
  icons._islandMonitor.width=60;TrioHooks.layout(r);
  near("island boundary is not a translation",r.type.visualLeft(),x);
  {
   // Xiaomi 14: 379px icon row, 262px of it covered by two islands,
   // then up to 12px more during the release spring.
   TrioHooks.Row pair=row();
   Icons bar=(Icons)pair.mStatusIcon;
   bar.layout(0,0,379,88);bar.density=3;
   pair.layout(0,0,491,88);pair.meter.layout(379,0,491,88);
   pair.type.visibility=View.GONE;
   pair.signal.mw=119;pair.signal.mh=53;
   pair.perf.stable=54;
   bar._islandMonitor.width=262;
   TrioHooks.reserve(pair);TrioHooks.layout(pair);
   ok("dual SIM columns still present with two islands",pair.signal.alpha==1);
   near("4dp spring plus 1dp separation",pair.signal.visualLeft(),262+12+3);
   bar._islandMonitor.width=0;
   TrioHooks.reserve(pair);TrioHooks.layout(pair);
   near("full signal width after the island leaves",pair.signal.sx,1);
   near("power returns after the island leaves",pair.perf.alpha,1);
  }
  icons._islandMonitor.width=100;TrioHooks.layout(r);bounded(r,100);
  ok("width pressure drops the lowest priority item",r.type.alpha==0 && r.signal.alpha==1 && r.perf.alpha==1);
  near("survivors fit at their original size",r.signal.sx,1);
  TrioHooks.reserve(r);near("reservation excludes dropped type and its margins",icons.pr,72);
  icons._islandMonitor.width=250;TrioHooks.layout(r);
  for(View v:views(r))ok("fully covered strip hides without changing visibility",v.alpha==0 && v.visibility==View.VISIBLE);
  icons._islandMonitor.blocked=true;TrioHooks.layout(r);
  for(View v:views(r))ok("blocked monitor restores strip",v.alpha==1 && v.sx==1);
  icons._islandMonitor.blocked=false;icons._islandMonitor.width=0;TrioHooks.layout(r);
  TrioHooks.reserve(r);
  int writes=icons.paddingWrites;TrioHooks.reserve(r);
  near("repeated reservation does not accumulate",icons.pr,114);ok("stable reserve does not request layout",icons.paddingWrites==writes);
  for(View v:views(r))v.visibility=View.GONE;TrioHooks.reserve(r);
  near("last member removal restores padding",icons.pr,4);
  r=row();icons=(Icons)r.mStatusIcon;icons.layout(0,0,70,40);TrioHooks.layout(r);bounded(r,2);
  ok("former clamp overlap case shrinks",r.signal.sx<1);
  for(int dp=8;dp<=26;dp++){
   r=row();r.type.mh=3*dp;r.type.mw=4*dp;
   TrioHooks.reserve(r);TrioHooks.layout(r);
   ok("#65: 5G remains visible at "+dp+"dp",r.type.alpha==1 && r.type.sy>0 && r.type.sy*r.type.mh<=40.001f);
   ok("height pressure keeps both neighbours",r.signal.alpha==1 && r.perf.alpha==1);
   bounded(r,2);
   r.signal.visibility=r.perf.visibility=View.GONE;
   TrioHooks.reserve(r);TrioHooks.layout(r);
   ok("a lone 5G label cannot drop itself",r.type.alpha==1 && r.type.sx>0);
   near("height fit uses the available row",r.type.sy,Math.min(1f,40f/r.type.mh));
  }
  r=row();r.mStatusIcon=null;TrioHooks.layout(r);for(View v:views(r))ok("no row means no unreserved painting",v.alpha==0);
  r=row();icons=(Icons)r.mStatusIcon;
  r.signal.mh=100;TrioHooks.layout(r);bounded(r,2);near("height fits whole strip",r.signal.sy,0.4f);
  ok("layout schedules matching scaled reservation",r.posted.size()==1);
  TrioHooks.layout(r);ok("layout coalesces pending reservation",r.posted.size()==1);
  r.posted.remove().run();near("scaled strip reserves its actual width",icons.pr,48);
  ok("reservation settles without an endless post loop",r.posted.isEmpty());
  ok("100px native icon still fits after scaling",200-icons.pr-100>=icons.pl);
  icons._islandMonitor.width=250;TrioHooks.layout(r);r.posted.remove().run();
  near("fully covered strip returns padding",icons.pr,4);
  icons._islandMonitor.width=0;TrioHooks.layout(r);
  ok("uncovering requests reservation after padding was returned",r.posted.size()==1);
  r.posted.remove().run();near("uncovered strip gets its reservation back",icons.pr,48);
  // Exercise the real adapter, including padding, mirroring, island lookup and
  // fractional view transforms across many constrained frames.
  for(int rtl=0;rtl<2;rtl++)for(int width=20;width<=240;width+=11)for(int boundary=0;boundary<width;boundary+=17){
   r=row();icons=(Icons)r.mStatusIcon;r.dir=rtl;icons.dir=rtl;
   // Restore then switch direction so saved base padding remains unmodified.
   for(View v:views(r))v.visibility=View.GONE;TrioHooks.reserve(r);
   icons.setPadding(rtl==0?2:4,0,rtl==0?4:2,0);
   for(View v:views(r))v.visibility=View.VISIBLE;
   icons.layout(0,0,width,40);icons._islandMonitor.width=boundary;
   TrioHooks.reserve(r);TrioHooks.layout(r);
   bounded(r,boundary==0?2:boundary+13);
  }
  System.out.println("PASS: OS4 strip / "+checks+" assertions (production layout and reserve methods, simulated Views)");
 }
}
'@
& (Join-Path $jdk 'javac.exe') -nowarn -encoding UTF-8 -d $out $files
if($LASTEXITCODE){throw 'OS4 layout compilation failed'}
& (Join-Path $jdk 'java.exe') -cp $out io.github.yixing233.hyperduo.Os4LayoutTest
if($LASTEXITCODE){throw 'OS4 layout regression failed'}
