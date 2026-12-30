$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$jdk=Join-Path $root '.tools/jdk/jdk-21.0.12.1+1/bin'
$javac=Join-Path $jdk 'javac.exe';$java=Join-Path $jdk 'java.exe'
if(!(Test-Path $javac)){$javac='javac';$java='java'}
$trio=Join-Path $root 'app/src/main/java/io/github/yixing233/hyperduo'
$src=Join-Path $root 'work/capsule-zones/src/io/github/yixing233/hyperduo'
$classes=Join-Path $root 'work/capsule-zones/classes'
New-Item -ItemType Directory -Force $src,$classes | Out-Null
$probe=@'
package io.github.yixing233.hyperduo;
import android.graphics.Canvas;
import java.awt.image.BufferedImage;
import io.github.yixing233.hyperduo.TrioZones.Zone;
import io.github.yixing233.hyperduo.TrioZones.Part;
public class CapsuleZonesTest {
 static final int SIZE=960;static int checks;
 static void ok(String message,boolean result){if(!result)throw new AssertionError(message);checks++;}
 static TrioSettings config(){TrioSettings s=TrioSettings.defaults();s.trioStyle=Prefs.STYLE_CAPSULE;s.ringZones=Prefs.decodeLayout("7|3|8|6");s.showSim1=s.showSim2=s.showMobile=s.showValue=true;s.roleColors=false;s.trackAlpha=40;s.showWifi=false;s.showBolt=false;return s;}
 static BufferedImage paint(TrioSettings s,int battery,int mobile,int[] slots,String clock){
  TrioState.sClockText=clock;
  BufferedImage image=new BufferedImage(SIZE,SIZE,BufferedImage.TYPE_INT_ARGB);
  java.awt.Graphics2D g=image.createGraphics();
  TrioRenderer.drawInto(new Canvas(g),SIZE,SIZE,battery,false,false,false,false,-1,mobile,slots,"5GA",0xFF000000,s,true);
  g.dispose();return image;
 }
 static float[] transform(TrioSettings s){return TrioZones.viewTransform(SIZE,SIZE,0,TrioAppearance.of(s));}
 static void differencesBelongTo(BufferedImage a,BufferedImage b,TrioSettings s,Zone expected){
  int changed=0;long sumX=0,sumY=0;float[] t=transform(s);TrioAppearance appearance=TrioAppearance.of(s);
  for(int y=0;y<SIZE;y++)for(int x=0;x<SIZE;x++){
   if(a.getRGB(x,y)!=b.getRGB(x,y)){
    changed++;sumX+=x;sumY+=y;
    if(TrioZones.zoneAt(t,appearance,x+0.5f,y+0.5f)==null)throw new AssertionError(expected+" ink is assigned elsewhere at "+x+","+y);
   }
  }
  ok(expected+" has actual pixels",changed>0);
  // Edge-aligned readings can cross the hit-region seam at large sizes.
  ok(expected+" ink is centred in its cell",TrioZones.zoneAt(t,appearance,
      sumX/(float)changed+0.5f,sumY/(float)changed+0.5f)==expected);
 }
 static int alpha(BufferedImage image,TrioSettings s,int dot,boolean bottom){
  float x=TrioGeometry.capDotCx()+(dot-1.5f)*TrioGeometry.CAP_DOT_PITCH;
  float y=bottom?TrioGeometry.capDotBottomY():TrioGeometry.capDotTopY();
  float[] point=new float[2];TrioZones.toView(transform(s),x,y,point);
  return image.getRGB(Math.round(point[0]),Math.round(point[1]))>>>24;
 }
 static Part occupant(TrioSettings s,Zone zone,boolean charging,int wifi){return TrioZones.occupant(zone,TrioAppearance.of(s),79,charging,wifi,"5GA",2);}
 public static void main(String[] args){
  for(int stroke:new int[]{Prefs.MIN_RING_STROKE,Prefs.MAX_RING_STROKE})
   for(int clock:new int[]{Prefs.MIN_CLOCK_SIZE,Prefs.MAX_CLOCK_SIZE})
    for(int value:new int[]{Prefs.MIN_VALUE_SIZE,Prefs.MAX_VALUE_SIZE})
     for(int level:new int[]{5,100}){
      TrioSettings s=config();s.ringStroke=stroke;s.clockSize=clock;s.valueSize=value;
      BufferedImage on=paint(s,level,2,new int[]{2,4},"19:41");
      differencesBelongTo(on,paint(s,level,2,new int[]{2,4},""),s,Zone.LEFT);
      TrioSettings off=s.copy();off.showValue=false;
      differencesBelongTo(on,paint(off,level,2,new int[]{2,4},"19:41"),s,Zone.CENTRE);
      float[] t=transform(s);TrioAppearance a=TrioAppearance.of(s);
      for(int y=0;y<SIZE;y++)for(int x=0;x<SIZE;x++){
       if((on.getRGB(x,y)>>>24)>0 && TrioZones.zoneAt(t,a,x+0.5f,y+0.5f)==null)
        throw new AssertionError("capsule ink has no editable region at "+x+","+y);
      }
      checks++;
     }
  TrioSettings s=config();
  ok("clock occupies the left",occupant(s,Zone.LEFT,false,-1)==Part.CLOCK);
  ok("left cell can be cleared",TrioZones.assign(Zone.LEFT,false,null,s,2)!=null);
  ok("clock selection preserves the layout",TrioZones.withPiece(s,Zone.LEFT.ordinal(),Part.CLOCK).equals(s));
  ok("moving the clock to the right works",occupant(TrioZones.withPiece(s,Zone.CENTRE.ordinal(),Part.CLOCK),Zone.CENTRE,false,-1)==Part.CLOCK);
  for(Zone zone:new Zone[]{Zone.CENTRE,Zone.BOTTOM}){
   TrioZones.Assignment empty=TrioZones.assign(zone,false,null,s,2);
   ok("optional capsule region can be cleared",empty!=null);
   for(boolean charging:new boolean[]{false,true})for(int wifi:new int[]{-1,3}){
    ok("cleared capsule region stays empty",occupant(empty.settings,zone,charging,wifi)==null);
    ok("clearing preserves the left clock",occupant(empty.settings,Zone.LEFT,charging,wifi)==Part.CLOCK);
   }
  }
  for(Part part:new Part[]{Part.BOLT,Part.WIFI,Part.VALUE,Part.TYPE}){
   TrioZones.Assignment placed=TrioZones.assign(Zone.CENTRE,false,part,s,2);
   ok("right slot accepts "+part,placed!=null);
   ok("right slot renders "+part,occupant(placed.settings,Zone.CENTRE,part==Part.BOLT,3)==part);
   ok("capsule ignores the ring centring switch",placed.settings.valueCentred==s.valueCentred);
  }
  // Both slot-based styles can place the clock.
  // The rectangle still has no clock.
  {
   TrioSettings rectFrame=s.copy();rectFrame.trioStyle=Prefs.STYLE_RECT;
   for(Zone zone:Zone.values())ok("the rectangle has no clock slot",TrioZones.assign(zone,true,Part.CLOCK,rectFrame,2)==null);
   TrioSettings ringFrame=s.copy();ringFrame.trioStyle=Prefs.STYLE_RING;
   ok("the ring can place the clock",TrioZones.assign(Zone.CENTRE,false,Part.CLOCK,ringFrame,2)!=null);
  }
  BufferedImage weak=paint(s,79,1,null,"19:41"),zero=paint(s,79,0,null,"19:41");
  ok("first signal dot follows mobile level",alpha(weak,s,0,false)>alpha(zero,s,0,false));
  ok("second dot is inactive at mobile level one",alpha(weak,s,1,false)<alpha(weak,s,0,false));
  BufferedImage lowBattery=paint(s,5,1,null,"19:41");
  ok("signal strength is independent of battery",alpha(lowBattery,s,1,false)==alpha(weak,s,1,false));
  s.dualSim=true;BufferedImage dual=paint(s,79,0,new int[]{2,4},"19:41");
  ok("dual rows carry independent SIM readings",alpha(dual,s,2,true)>alpha(dual,s,2,false));
  s.dualSim=false;
  s.ringZones=Prefs.decodeLayout("8|3|7|6|5");
  s.mobileTypeMode=Prefs.MOBILE_TYPE_IN_RING;
  ok("fifth cell round trip","8|3|7|6|5".equals(Prefs.encodeLayout(s.ringZones)));
  ok("old four cells stay stable","7|3|8|6".equals(Prefs.encodeLayout(config().ringZones)));
  ok("middle resolves to type",occupant(s,Zone.MIDDLE,false,-1)==Part.TYPE);
  ok("middle rejects signal rows",!TrioZones.accepts(Zone.MIDDLE,Part.SIM_1,s));
  ok("middle draws a highlight",TrioZones.highlightBoxes(Zone.MIDDLE,TrioAppearance.of(s)).length==1);
  BufferedImage swapped=paint(s,79,0,new int[]{1,4},"19:41");
  ok("SIM follows placement when legacy dual is off",alpha(swapped,s,2,false)>alpha(swapped,s,2,true));
  TrioAppearance.Capsule charging=TrioAppearance.of(s).capsule(63,true,-1,"5G",2);
  ok("charging keeps two distinct SIM readings",TrioRenderer.capsuleRowLevel(charging.topSignal,new int[]{1,4},2)==4
      && TrioRenderer.capsuleRowLevel(charging.bottomSignal,new int[]{1,4},2)==1);
  s.capsuleLength=Prefs.MIN_CAPSULE_LENGTH;
  s.capsuleCentered=true;
  s.capsuleLeftDx=Prefs.MAX_CAPSULE_NUDGE_X;
  s.capsuleRightDx=Prefs.MIN_CAPSULE_NUDGE_X_RIGHT;
  BufferedImage shortCap=paint(s,100,2,null,"19:41");
  TrioSettings noValue=s.copy();noValue.showValue=false;
  BufferedImage without=paint(noValue,100,2,null,"19:41");
  int count=0;
  for(int y=0;y<SIZE;y++)for(int x=0;x<SIZE;x++)
   if(shortCap.getRGB(x,y)!=without.getRGB(x,y))count++;
  ok("maximum nudge leaves readable digits on shortest capsule",count>500);
  differencesBelongTo(shortCap,without,s,Zone.CENTRE);
  s.ringZones=Prefs.decodeLayout("7|3|8|1");
  TrioAppearance a=TrioAppearance.of(s);
  int[] winners=a.capsule(79,false,-1,"",2).parts;
  float[] t=transform(s);
  float[] point=new float[2];
  TrioZones.toView(t,TrioGeometry.CAP_INK_X+TrioGeometry.capInkW()/2-4,TrioGeometry.capInteriorCy(10),point);
  ok("centred value takes tap when left Wi-Fi is absent",
      TrioZones.zoneAt(t,a,winners,point[0],point[1])==Zone.CENTRE);
  ok("empty middle still has editor highlight",TrioZones.highlightBoxes(Zone.MIDDLE,a,winners).length==1);
  System.out.println("PASS: "+checks+" capsule editor, pixels, left clock and mobile signal checks");
 }
}
'@
$probePath=Join-Path $src 'CapsuleZonesTest.java'
[IO.File]::WriteAllText($probePath,$probe,[Text.UTF8Encoding]::new($false))
$sources=@(Get-ChildItem -Recurse -File -Filter *.java (Join-Path $root 'tests/shims') | ForEach-Object {$_.FullName})
foreach($file in @('Prefs.java','TrioSettings.java','TrioAppearance.java','TrioGeometry.java','TrioRenderer.java','TrioZones.java')){$sources+=Join-Path $trio $file}
$sources+=$probePath
& $javac -nowarn -encoding UTF-8 -d $classes $sources
if($LASTEXITCODE){throw 'Capsule editor compilation failed'}
& $java -Xmx512m -cp $classes io.github.yixing233.hyperduo.CapsuleZonesTest
if($LASTEXITCODE){throw 'Capsule editor verification failed'}
