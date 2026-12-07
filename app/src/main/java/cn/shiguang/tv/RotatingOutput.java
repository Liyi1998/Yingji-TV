package cn.shiguang.tv;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.SurfaceTexture;
import android.opengl.GLES11Ext;
import android.opengl.GLSurfaceView;
import android.view.Surface;
import android.util.Log;
import java.nio.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.microedition.khronos.egl.*;
import javax.microedition.khronos.opengles.GL10;
import static android.opengl.GLES20.*;

// Apply the decoder's texture matrix to the pixels, before the Sony video overlay.
// A 10-bit output keeps HLG/PQ. SDR displays get a bounded highlight roll-off.
final class RotatingOutput extends GLSurfaceView implements GLSurfaceView.Renderer {
    interface Sink { void available(Surface surface); void failed(); void match(int correction); }
    private final Sink sink;
    private final int transfer;
    private final int[] reference;
    private final boolean autoTurn,matchColor;
    private float lift,saturation;
    private final float[] st=new float[16];
    private final AtomicBoolean dirty=new AtomicBoolean();
    private final FloatBuffer verts=ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private volatile int angle;
    private volatile boolean disposed,tenBit;
    private SurfaceTexture texture;
    private Surface input;
    private boolean hasFrame,tagged;
    private int program,tex,vpWidth,vpHeight,trials;
    private static final String VERT=
        "attribute vec2 pos;uniform mat4 matrix;uniform vec2 rotation;varying vec2 uv;"+
        "void main(){gl_Position=vec4(pos,0.,1.);vec2 p=mat2(rotation.x,rotation.y,-rotation.y,rotation.x)*pos;"+
        "uv=(matrix*vec4(p*.5+.5,0.,1.)).xy;}";
    private static final String FRAG=
        "#extension GL_OES_EGL_image_external : require\nprecision highp float;"+
        "varying vec2 uv;uniform samplerExternalOES movie;uniform int mapMode;uniform vec2 adjust;"+
        "vec3 hlg(vec3 v){return mix(v*v/3.,(exp((v-.55991073)/.17883277)+.28466892)/12.,step(.5,v));}"+
        "vec3 pq(vec3 v){vec3 p=pow(v,vec3(1./78.84375));return pow(max(p-.8359375,0.)/max(18.8515625-18.6875*p,.00001),vec3(1./.1593017578))*10.;}"+
        "void main(){vec3 c=texture2D(movie,uv).rgb;"+
        "if(mapMode>0){vec3 x=mapMode==7?hlg(c):pq(c);"+
        "float y=max(dot(x,vec3(.2627,.678,.0593)),.00001);"+
        "if(mapMode==7)x*=pow(y,.2);"+
        "x=mat3(1.66049,-.12455,-.01815,-.58764,1.13290,-.10058,-.07285,-.00835,1.11873)*x;"+
        "x=max(x,0.)*4.;float peak=max(x.r,max(x.g,x.b));"+
        "if(peak>.72)x*=(.72+.28*(1.-exp(-3.57143*(peak-.72))))/peak;"+
        "c=pow(clamp(x,0.,1.),vec3(1./2.2));}"+
        "if(adjust.x>0.||adjust.y>0.){"+
        "c*=1.+adjust.x*(1.-max(max(c.r,c.g),c.b));"+
        "float l=dot(c,vec3(.2126,.7152,.0722));"+
        "float edge=min(min(min(c.r,c.g),c.b),1.-max(max(c.r,c.g),c.b));"+
        "c+=(c-vec3(l))*min(adjust.y,max(edge,0.));}gl_FragColor=vec4(c,1.);}";
    RotatingOutput(Context c,int transfer,int degrees,int[] ref,boolean manual,int mode,Sink listener){
        super(c);this.transfer=transfer;sink=listener;angle=degrees;reference=ref;
        autoTurn=!manual;matchColor=mode>0&&(transfer==3||transfer==6||transfer==7);
        verts.put(new float[]{-1,-1, 1,-1, -1,1, 1,1}).position(0);
        setEGLContextClientVersion(2);
        boolean hdr=mode!=2&&(transfer==6||transfer==7);
        if(hdr)getHolder().setFormat(PixelFormat.RGBA_1010102);
        setEGLConfigChooser((egl,d)->{
            for(int bits:hdr?new int[]{10,8}:new int[]{8}){
                int[] attrs={EGL10.EGL_RED_SIZE,bits,EGL10.EGL_GREEN_SIZE,bits,EGL10.EGL_BLUE_SIZE,bits,
                    EGL10.EGL_RENDERABLE_TYPE,4,EGL10.EGL_SURFACE_TYPE,EGL10.EGL_WINDOW_BIT,EGL10.EGL_NONE};
                int[] count={0};EGLConfig[] configs=new EGLConfig[32];
                if(egl.eglChooseConfig(d,attrs,configs,configs.length,count)){
                    for(int i=0;i<count[0];i++){
                        int[] val={0};egl.eglGetConfigAttrib(d,configs[i],EGL10.EGL_RED_SIZE,val);
                        if(val[0]==bits){tenBit=bits==10;return configs[i];}
                    }
                }
            }
            throw new IllegalStateException("No RGB surface config");
        });
        setRenderer(this);setRenderMode(RENDERMODE_WHEN_DIRTY);
    }
    void turn(int a){angle=a;requestRender();}
    private int compile(int type,String src){
        int id=glCreateShader(type);glShaderSource(id,src);glCompileShader(id);
        int[] ok={0};glGetShaderiv(id,GL_COMPILE_STATUS,ok,0);
        if(ok[0]==0)throw new IllegalStateException("shader");
        return id;
    }
    public void onSurfaceCreated(GL10 ignored,EGLConfig config){
        if(disposed)return;
        try{
            program=glCreateProgram();
            glAttachShader(program,compile(GL_VERTEX_SHADER,VERT));glAttachShader(program,compile(GL_FRAGMENT_SHADER,FRAG));
            glBindAttribLocation(program,0,"pos");glLinkProgram(program);
            int[] a={0};glGetProgramiv(program,GL_LINK_STATUS,a,0);
            if(a[0]==0)throw new IllegalStateException("link");
            glGenTextures(1,a,0);tex=a[0];
            int target=GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
            glBindTexture(target,tex);
            glTexParameteri(target,GL_TEXTURE_MIN_FILTER,GL_LINEAR);glTexParameteri(target,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
            glTexParameteri(target,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(target,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
            texture=new SurfaceTexture(tex);texture.setOnFrameAvailableListener(t->{if(!disposed){dirty.set(true);requestRender();}});
            Surface output=new Surface(texture);input=output;hasFrame=false;
            post(()->{if(!disposed)sink.available(output);});
        }catch(RuntimeException e){post(()->{if(!disposed)sink.failed();});}
    }
    public void onSurfaceChanged(GL10 ignored,int w,int h){
        vpWidth=w;vpHeight=h;
        tagged=tenBit&&HdrWindow.tag(getHolder().getSurface(),transfer);
        Log.i("YingjiDisplay","gpu transfer="+transfer+" tenBit="+tenBit+" tagged="+tagged+" size="+w+"x"+h);
    }
    private void draw(int w,int h){
        glViewport(0,0,w,h);glDrawArrays(GL_TRIANGLE_STRIP,0,4);
    }
    public void onDrawFrame(GL10 ignored){
        if(disposed||texture==null)return;
        if(dirty.getAndSet(false)){
            try{texture.updateTexImage();texture.getTransformMatrix(st);hasFrame=true;}
            catch(RuntimeException e){return;}
        }
        if(!hasFrame)return;
        glUseProgram(program);glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,tex);
        glVertexAttribPointer(0,2,GL_FLOAT,false,0,verts);glEnableVertexAttribArray(0);
        glUniformMatrix4fv(glGetUniformLocation(program,"matrix"),1,false,st,0);
        int a=angle;
        glUniform2f(glGetUniformLocation(program,"rotation"),a==0?1:a==180?-1:0,a==90?1:a==270?-1:0);
        glUniform1i(glGetUniformLocation(program,"mapMode"),!tagged&&(transfer==6||transfer==7)?transfer:0);
        if(trials==0)Log.i("YingjiDisplay","matrix="+Math.round(st[0])+","+Math.round(st[1])+","+Math.round(st[4])+","+Math.round(st[5])+" manual="+a);
        int adjust=glGetUniformLocation(program,"adjust");
        boolean tune=matchColor&&!tagged;
        glUniform2f(adjust,0,0);
        if(trials<4&&reference!=null&&(autoTurn||tune)&&vpWidth>=24&&vpHeight>=24){
            trials++;
            draw(24,24);
            ByteBuffer buf=ByteBuffer.allocateDirect(24*24*4);
            glReadPixels(0,0,24,24,GL_RGBA,GL_UNSIGNED_BYTE,buf);
            int[] frame=new int[24*24];
            for(int y=0;y<24;y++)for(int x=0;x<24;x++){
                int i=((23-y)*24+x)*4;
                frame[y*24+x]=((buf.get(i)&255)<<16)|((buf.get(i+1)&255)<<8)|(buf.get(i+2)&255);
            }
            int match=MovieSurface.correction(reference,frame);
            if(match>=0){trials=6;Log.i("YingjiDisplay","preview correction="+match);
                if(tune){
                    PreviewColor fit=PreviewColor.measure(reference,frame,match);
                    lift=fit.lift;saturation=fit.saturation;
                    Log.i("YingjiDisplay","preview lift="+lift+" saturation="+saturation);
                }
                if(autoTurn&&match!=0)post(()->{if(!disposed)sink.match(match);});}
        }
        else trials=6;
        if(tune)glUniform2f(adjust,lift,saturation);
        draw(vpWidth,vpHeight);
    }
    void dispose(){
        disposed=true;
        queueEvent(()->{if(input!=null)input.release();if(texture!=null)texture.release();});
    }
}
