package cn.shiguang.tv;

import java.util.Arrays;

/** Estimate once on an aligned thumbnail. Ignore borders, shadows and highlights. */
final class PreviewColor {
    final float lift, saturation;
    PreviewColor(float lift,float saturation){this.lift=lift;this.saturation=saturation;}
    static int gray(int rgb){return (3*((rgb>>16)&255)+6*((rgb>>8)&255)+(rgb&255))/10;}
    static int peak(int rgb){return Math.max((rgb>>16)&255,Math.max((rgb>>8)&255,rgb&255));}
    static int span(int rgb){return peak(rgb)-Math.min((rgb>>16)&255,Math.min((rgb>>8)&255,rgb&255));}
    static PreviewColor measure(int[] ref,int[] frame,int turn){
        float[] light=new float[400],color=new float[400];
        int nl=0,nc=0;
        for(int y=2;y<22;y++)for(int x=2;x<22;x++){
            int col=x,row=y;
            for(int k=0;k<turn;k+=90){int t=col;col=23-row;row=t;}
            int p=frame[y*24+x],q=ref[row*24+col];
            int a=gray(p),b=gray(q),max=peak(p);
            if(a<32||b<32||max>223||peak(q)>245||Math.abs(a-b)>55)continue;
            light[nl++]=(b-a)/(a*(1f-max/255f));
            // Normalize by intensity so a brightness difference isn't counted twice.
            if(span(p)>=14&&span(q)>=8)color[nc++]=(float)span(q)*a/(span(p)*b)-1f;
        }
        return new PreviewColor(adjust(light,nl,80,.27f),adjust(color,nc,48,.10f));
    }
    private static float adjust(float[] v,int n,int required,float cap){
        if(n<required)return 0;
        Arrays.sort(v,0,n);
        if(v[n/2]<.025f||v[n*2/5]<=0)return 0;
        return Math.min(cap,.8f*v[n/2]);
    }
}
