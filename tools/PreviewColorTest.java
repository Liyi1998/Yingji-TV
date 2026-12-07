package cn.shiguang.tv;

import java.util.Arrays;

// Standalone JVM checks. No device or photo files required.
public final class PreviewColorTest {
    static int[] sample(int rgb){
        int[] pixels=new int[24*24];
        Arrays.fill(pixels,rgb);
        return pixels;
    }
    static void expect(boolean test,String what){
        if(!test)throw new AssertionError(what);
    }
    static void unchanged(int[] ref,int[] frame){
        PreviewColor c=PreviewColor.measure(ref,frame,0);
        expect(c.lift==0&&c.saturation==0,"no adjustment");
    }
    public static void main(String[] args){
        int[] frame=sample(0x806050);
        unchanged(frame,frame);
        unchanged(sample(0x60483c),frame);
        unchanged(sample(0x101010),sample(0x080808));
        unchanged(sample(0xffffff),sample(0xefefef));
        int[] partial=frame.clone();
        Arrays.fill(partial,0,180,0xb08050);
        unchanged(partial,frame);
        PreviewColor gray=PreviewColor.measure(sample(0x888888),sample(0x808080),0);
        expect(gray.lift>0&&gray.lift<.27f&&gray.saturation==0,"neutral light");
        PreviewColor vivid=PreviewColor.measure(sample(0xb08050),frame,0);
        expect(vivid.lift==.27f&&vivid.saturation==.10f,"bounded color and light");
        PreviewColor chroma=PreviewColor.measure(sample(0x905940),frame,0);
        expect(chroma.lift==0&&chroma.saturation>0,"chroma only");
        for(int turn:new int[]{0,90,180,270}){
            int[] ref=new int[576];
            for(int i=0;i<576;i++){
                frame[i]=0x010101*(50+((i*139)%158));
                int col=i%24,row=i/24;
                for(int k=0;k<turn;k+=90){int t=col;col=23-row;row=t;}
                ref[row*24+col]=frame[i]+0x060606;
            }
            PreviewColor match=PreviewColor.measure(ref,frame,turn);
            expect(match.lift>0&&match.saturation==0,"alignment "+turn);
        }
        System.out.println("PreviewColor: 12 checks passed");
    }
}
