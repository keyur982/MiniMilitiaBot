package dev.keyur.lanbotlab;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Experimental pixel heuristic, not a trained model. Independent of player names,
 * character costumes and map textures; tuned to the observed classic v0.14.4 HUD.
 * Uses only in-memory RGBA screen pixels. Coordinates are full captured-frame pixels.
 */
final class VisionEngine {
    static final class Marker {
        final int x, y, redWidth, whiteWidth;
        Marker(int x, int y, int redWidth, int whiteWidth) {
            this.x = x; this.y = y; this.redWidth = redWidth; this.whiteWidth = whiteWidth;
        }
    }
    static final class Result {
        final int width, height, viewportLeft, viewportRight;
        final int health, fuel;
        final boolean hudVisible, diagnosticOnly;
        final int hudBorders, barCandidates;
        final long frameAt, processingMs;
        final List<Marker> markers;
        Result(int w, int h, int left, int right, int health, int fuel, boolean hud,
               long frameAt, long processingMs, List<Marker> markers, int hudBorders, int barCandidates, boolean diagnosticOnly) {
            width=w; height=h; viewportLeft=left; viewportRight=right;
            this.health=health; this.fuel=fuel; hudVisible=hud;
            this.frameAt=frameAt; this.processingMs=processingMs;
            this.hudBorders=hudBorders; this.barCandidates=barCandidates; this.diagnosticOnly=diagnosticOnly;
            this.markers=Collections.unmodifiableList(new ArrayList<>(markers));
        }
    }
    private int width, height, stride, pixel;
    private byte[] bytes;
    // Worker-confined reusable masks. One scan, then cheap run/label validation.
    private boolean[] red, white;
    private int[] whiteColCounts;
    private int barsSeen;

    Result analyze(byte[] frame, int w, int h, int rowStride, int pixelStride, long frameAt) {
        long started = System.nanoTime();
        if (w < h || w < 320 || h < 150 || pixelStride < 3 || rowStride < w * pixelStride
            || (long)(h-1)*rowStride+(long)(w-1)*pixelStride+3 > frame.length)
            return new Result(w,h,0,w,-1,-1,false,frameAt,0,Collections.emptyList(),0,0,true);
        width=w; height=h; stride=rowStride; pixel=pixelStride; bytes=frame;
        try {
            final int size=w*h;
            if (red == null || red.length != size) { red=new boolean[size]; white=new boolean[size]; }
            int left=blackEdge(false), right=w-blackEdge(true);
            if (right-left < .75f*w) {left=0;right=w;}
            int vw=right-left;
            int gaugeLeft=left+round(vw*.296), gaugeRight=left+round(vw*.405);
            int borderCount=0;
            for (double y : new double[]{.037,.062,.083,.109})
                if (borderFraction(gaugeLeft,gaugeRight,round(h*y)) >= .48) borderCount++;
            boolean hud=borderCount>=3;
            int health=hud?gauge(gaugeLeft,gaugeRight,.050,true):-1;
            int fuel=hud?gauge(gaugeLeft,gaugeRight,.095,false):-1;
            // Vision-only diagnostic: HUD geometry must not block marker inspection.
            // A failed HUD check or relaxed match produces AMBER, not confirmed cyan.
            // No detection result is connected to touch control.
            buildMasks(false);
            barsSeen=0;
            List<Marker> picked=findMarkers(left,right,false);
            int strictBars=barsSeen;
            boolean relaxed=false;
            if (picked.isEmpty()) {
                buildMasks(true);
                barsSeen=0;
                picked=findMarkers(left,right,true);
                relaxed=true;
            }
            return new Result(w,h,left,right,health,fuel,hud,frameAt,
                    (System.nanoTime()-started)/1_000_000,picked,borderCount,
                    Math.max(strictBars,barsSeen),!hud||health<=0||relaxed);
        } finally {
            bytes=null; // never retain a reference to a frame after analysis
        }
    }

    private static int round(double f) {return (int)Math.round(f);}
    private int idx(int x,int y) {return y*stride+x*pixel;}
    private int r(int i){return bytes[i]&255;}
    private int g(int i){return bytes[i+1]&255;}
    private int b(int i){return bytes[i+2]&255;}

    private int blackEdge(boolean right) {
        for (int n=0;n<round(width*.12);n++) {
            int x=right?width-1-n:n, count=0, dark=0;
            for (int y=height/12;y<height-height/12;y+=4) {
                int i=idx(x,y);count++;
                if (Math.max(r(i),Math.max(g(i),b(i)))<=16) dark++;
            }
            if (dark < count*.96) return n;
        }
        return 0; // don't mistake a large dark scene for a letterbox
    }
    private double borderFraction(int x0,int x1,int center) {
        double best=0;
        int radius=Math.max(2,round(height*.004));
        for(int y=Math.max(0,center-radius);y<=Math.min(height-1,center+radius);y++) {
            int count=0;
            for(int x=x0;x<x1;x++) {
                int i=idx(x,y), r=r(i),g=g(i),b=b(i);
                int min=Math.min(r,Math.min(g,b)),max=Math.max(r,Math.max(g,b));
                if(min>=165 && max-min<=45)count++;
            }
            best=Math.max(best,(double)count/Math.max(1,x1-x0));
        }
        return best;
    }
    private int gauge(int x0,int x1,double cy,boolean health) {
        int y0=round(height*(cy-.006)), y1=round(height*(cy+.006));
        int filled=0;
        for(int x=x0;x<x1;x++) {
            int count=0;
            for(int y=y0;y<=y1;y++) {
                int i=idx(x,y),r=r(i),g=g(i),b=b(i);
                boolean hit=health ? (r>120&&b>115&&r-g>65&&b-g>60)
                    : (b>125&&b-r>60&&b-g>60);
                if(hit)count++;
            }
            if(count>(y1-y0+1)*.4)filled++;
        }
        return (int)(100.0*filled/Math.max(1,x1-x0));
    }
    private void buildMasks(boolean relaxed) {
        for(int y=0;y<height;y++) {
            int source=y*stride, dest=y*width;
            for(int x=0;x<width;x++,source+=pixel,dest++) {
                int r=r(source),g=g(source),b=b(source);
                red[dest]=relaxed ? r>=145 && r-g>=60 && r-b>=60 && g<155 && b<155
                    : r>=155 && r-g>=85 && r-b>=80 && g<125 && b<125;
                int min=Math.min(r,Math.min(g,b)),max=Math.max(r,Math.max(g,b));
                white[dest]=relaxed ? min>=190&&max-min<=43 : min>=208&&max-min<=37;
            }
        }
    }
    private List<Marker> findMarkers(int left,int right,boolean relaxed) {
        int vw=right-left,h=height,w=width;
        int minLength=relaxed?Math.max(4,round(h*.008)):Math.max(6,round(h*.012)), maxLength=round(h*.085);
        int maxHalf=round(h*.055), minThickRows=Math.max(3,round(h*.006));
        int colsNeeded=relaxed?Math.max(8,round(h*.016)):Math.max(10,round(h*.019));
        if (whiteColCounts==null || whiteColCounts.length<maxHalf*2+1)
            whiteColCounts=new int[maxHalf*2+1];
        ArrayList<Marker> raw=new ArrayList<>();
        for(int y=round(h*.11);y<round(h*.97);y++) {
            int row=y*w;
            for(int x=left;x<right;) {
                if(!red[row+x]) {x++;continue;}
                int start=x;
                while(x<right&&red[row+x])x++;
                int end=x, length=end-start;
                if(length<minLength||length>maxLength)continue;
                int cx=(start+end)/2;
                // Screen-edge joystick regions and dense upper HUD are unreliable.
                if (y<h*.145&&cx>left+vw*.27&&cx<left+vw*.77)continue;
                if (y>h*.53&&(cx<left+vw*.20||cx>left+vw*.80))continue;
                int above=0,below=0;
                for(int i=start;i<end;i++) {
                    if(red[(y-1)*w+i])above++;
                    if(red[(y+1)*w+i])below++;
                }
                if(Math.max(above,below)<length*.60&&length<round(h*.024))continue;
                barsSeen++;
                int nx0=Math.max(left,cx-maxHalf),nx1=Math.min(right,cx+maxHalf+1);
                int ny0=Math.max(0,y-round(h*.028)),ny1=Math.max(ny0+1,y-Math.max(1,round(h*.003)));
                int cols=nx1-nx0, whiteCount=0, activeRows=0;
                java.util.Arrays.fill(whiteColCounts,0,cols,0);
                for(int yy=ny0;yy<ny1;yy++) {
                    int line=yy*w, rowCount=0;
                    for(int i=nx0;i<nx1;i++)if(white[line+i]) {
                        rowCount++; whiteColCounts[i-nx0]++;
                    }
                    whiteCount+=rowCount;
                    if(rowCount>=3)activeRows++;
                }
                double density=(double)whiteCount/((ny1-ny0)*cols);
                if(density<(relaxed?.075:.10)||density>.55||activeRows<minThickRows)continue;
                int active=0,l=0,r=0;
                for(int i=0;i<cols;i++) if(whiteColCounts[i]>=2) {
                    active++;
                    if(nx0+i<cx)l++; else r++;
                }
                if(active<colsNeeded||l<2||r<2)continue;
                raw.add(new Marker(cx,y,length,active));
            }
        }
        // One marker may have multiple red rows. Prefer the longest validated run.
        raw.sort(Comparator.comparingInt((Marker m)->m.redWidth).reversed());
        ArrayList<Marker> result=new ArrayList<>();
        for(Marker m:raw) {
            boolean duplicate=false;
            for(Marker n:result)if(Math.abs(m.x-n.x)<h*.07&&Math.abs(m.y-n.y)<h*.025) {
                duplicate=true;break;
            }
            if(!duplicate)result.add(m);
            if(result.size()>=12)break; // bounded diagnostic display
        }
        return result;
    }
}
