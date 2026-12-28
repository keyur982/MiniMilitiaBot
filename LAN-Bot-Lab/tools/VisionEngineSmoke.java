package dev.keyur.lanbotlab;

/**
 * Pure Java deterministic test for the same VisionEngine used by the Android app.
 * Shapes are synthetic diagnostic pixels, not game artwork or captured screenshots.
 */
public final class VisionEngineSmoke {
    static final int W=1280,H=576,L=57;
    static byte[] image(int backgroundR,int backgroundG,int backgroundB,int health,int fuel) {
        byte[] f=new byte[W*H*4];
        fill(f,L,0,W,H,backgroundR,backgroundG,backgroundB);
        int x0=L+(int)Math.round((W-L)*.296), x1=L+(int)Math.round((W-L)*.405);
        for(double y : new double[]{.037,.062,.083,.109}) {
            int row=(int)Math.round(H*y);fill(f,x0,row,x1,row+1,245,245,245);
        }
        int hx=x0+(x1-x0)*health/100, fx=x0+(x1-x0)*fuel/100;
        fill(f,x0,25,hx,33,210,5,215);
        fill(f,x0,51,fx,59,5,10,240);
        return f;
    }
    static void fill(byte[] f,int x0,int y0,int x1,int y1,int r,int g,int b) {
        for(int y=y0;y<y1;y++)for(int x=x0;x<x1;x++) {
            int i=(y*W+x)*4; f[i]=(byte)r; f[i+1]=(byte)g;f[i+2]=(byte)b;f[i+3]=(byte)255;
        }
    }
    static void marker(byte[] f,int x,int y) {
        // Stylized abstract "label": narrow white vertical columns.
        for(int dx=-24;dx<24;dx+=4)fill(f,x+dx,y-13,x+dx+2,y-5,250,250,250);
        fill(f,x-15,y,x+15,y+2,250,5,5);
    }
    static VisionEngine.Result analyze(VisionEngine e,byte[] f) {
        return e.analyze(f,W,H,W*4,4,1L);
    }
    static void require(boolean ok,String message) {if(!ok)throw new AssertionError(message);}
    public static void main(String[] args) {
        VisionEngine e=new VisionEngine();
        byte[] f=image(70,95,82,62,41);
        marker(f,510,325); marker(f,795,220);
        // A long single red beam shouldn't count as a name/health marker.
        fill(f,200,200,600,201,255,0,0);
        VisionEngine.Result a=analyze(e,f);
        require(a.hudVisible,"HUD detected");
        require(Math.abs(a.health-62)<=3,"health estimate: "+a.health);
        require(Math.abs(a.fuel-41)<=3,"fuel estimate: "+a.fuel);
        require(a.markers.size()==2&&!a.diagnosticOnly,"two strict markers: "+a.markers.size());
        byte[] different=image(130,102,65,99,8);marker(different,730,365);
        VisionEngine.Result b=analyze(e,different);
        require(b.markers.size()==1,"marker on changed background");
        byte[] empty=image(70,95,82,0,100);marker(empty,510,325);
        require(analyze(e,empty).diagnosticOnly,"zero HP must never be a confirmed result");
        byte[] menu=new byte[W*H*4]; marker(menu,510,325);
        VisionEngine.Result probe=analyze(e,menu);
        require(!probe.hudVisible && probe.diagnosticOnly,"HUD-less candidates are probe-only");
        require(probe.markers.size()==1,"HUD-gate failure must not hide diagnostic candidate");
        System.out.println("LAN Bot Lab vision smoke tests passed");
    }
}
