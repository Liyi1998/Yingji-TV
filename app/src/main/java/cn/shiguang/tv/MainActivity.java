package cn.shiguang.tv;

import android.app.*;
import android.os.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.*;
import android.text.method.PasswordTransformationMethod;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import androidx.recyclerview.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.io.IOException;
import static android.view.ViewGroup.LayoutParams.*;
import static android.view.KeyEvent.*;

public class MainActivity extends Activity {
    static final int BG=0xff141414,WHITE=0xfffafafa,MUTED=0xffaaaaaa,FIELD=0xff292929;
    static final int PAGE=60;
    float unit;
    final Handler ui=new Handler(Looper.getMainLooper());
    final ExecutorService work=Executors.newFixedThreadPool(3);
    SharedPreferences prefs;
    Session session;
    Pictures pictures;
    FrameLayout root,viewer;
    RecyclerView grid;
    GridLayoutManager manager;
    GridAdapter adapter;
    static final int SHARED=2, SETTINGS=3;
    boolean mine,refreshShares;
    final TextView[] shareTabs=new TextView[2];
    TextView subtitle,empty,retry;
    final ArrayList<Item> items=new ArrayList<>();
    final ArrayList<Object> rows=new ArrayList<>();
    final HashSet<String> seen=new HashSet<>();
    int gen,tab,selected,albumPos,offset,viewPos,viewGen;
    boolean demo,loading,more,inLibrary,slide;
    Item album;
    String[] samples={};
    long lastBack;
    ImageView big;
    TextView hint,caption,issue;
    MovieSurface video;
    boolean preparingVideo,playWhenReady;
    final Runnable hideInfo=()->{if(caption!=null){caption.setVisibility(View.GONE);hint.setVisibility(View.GONE);}};
    final Runnable advance=()->{if(slide&&viewer!=null)move(1);};
    int d(float n){return Math.round(n*unit);}
    FrameLayout.LayoutParams at(int w,int h,int gravity,int x,int y){
        FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(w<0?w:d(w),h<0?h:d(h),gravity);
        if((gravity&Gravity.HORIZONTAL_GRAVITY_MASK)==Gravity.RIGHT)p.rightMargin=d(x);else p.leftMargin=d(x);
        if((gravity&Gravity.VERTICAL_GRAVITY_MASK)==Gravity.BOTTOM)p.bottomMargin=d(y);else p.topMargin=d(y);
        return p;
    }
    GradientDrawable box(int color,float r,int line,int edge){
        GradientDrawable b=new GradientDrawable();b.setColor(color);b.setCornerRadius(d(r));
        if(line>0)b.setStroke(d(line),edge);
        return b;
    }
    TextView text(String s,float size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(0,d(size));t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif",bold?Typeface.BOLD:Typeface.NORMAL));
        t.setGravity(Gravity.CENTER_VERTICAL);t.setIncludeFontPadding(false);
        t.setSingleLine();t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }
    TextView button(String s,boolean primary,Runnable action){
        TextView b=text(s,14,WHITE,true);b.setGravity(Gravity.CENTER);b.setFocusable(true);
        b.setDefaultFocusHighlightEnabled(false);b.setId(View.generateViewId());b.setOnClickListener(v->action.run());
        b.setOnFocusChangeListener((v,f)->{
            b.setTextColor(f?BG:WHITE);
            b.setBackground(box(f?WHITE:primary?FIELD:0xff1e1e1e,5,f||primary?0:1,0xff444444));
            v.animate().scaleX(f?1.035f:1).scaleY(f?1.035f:1).setDuration(105).start();
        });b.getOnFocusChangeListener().onFocusChange(b,false);return b;
    }
    EditText input(String placeholder,String value,int type,int ime){
        EditText e=new EditText(this);e.setId(View.generateViewId());e.setTextSize(0,d(14));
        e.setTextColor(WHITE);e.setHintTextColor(MUTED);e.setSingleLine();e.setHint(placeholder);
        e.setInputType(type|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);e.setImeOptions(ime|EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.setText(value);e.setPadding(d(13),0,d(13),0);e.setSelectAllOnFocus(true);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);e.setSaveEnabled(false);
        e.setOnFocusChangeListener((v,f)->v.setBackground(box(f?FIELD:BG,5,1,f?WHITE:0xff666666)));
        e.getOnFocusChangeListener().onFocusChange(e,false);
        return e;
    }
    void immersive(){getWindow().getDecorView().setSystemUiVisibility(5894);}
    @Override public void onWindowFocusChanged(boolean has){super.onWindowFocusChanged(has);if(has)immersive();}
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);immersive();
        android.util.DisplayMetrics screen=new android.util.DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(screen);
        unit=Math.min(screen.widthPixels/960f,screen.heightPixels/540f);
        prefs=getSharedPreferences("session",0);pictures=new Pictures(this);
        try{samples=getAssets().list("demo");Arrays.sort(samples);}catch(Exception ignored){}
        root=new FrameLayout(this);root.setBackgroundColor(BG);setContentView(root);
        if(prefs.contains("sealed")){
            try{
                Session s=new Session(this,prefs.getString("server",""));
                root.addView(text("正在连接飞牛…",16,WHITE,false),at(-2,-2,Gravity.CENTER,0,0));
                int v=++gen;work.execute(()->{boolean ok=s.restore();ui.post(()->{
                    if(gen!=v)return;
                    if(ok){session=s;library(false);}else login("请重新登录飞牛");
                });});return;
            }catch(Exception ignored){}
        }
        login("");
    }
    Item sample(int i,boolean folder){
        long time=new GregorianCalendar(2026,9,18-i/10,14,30).getTimeInMillis();
        return new Item(samples[i%samples.length],folder?new String[]{"山与湖","远行","林间漫步","海岸线"}[i/4]:"风景影集",time,folder,false,folder?"4 张":"",null);
    }
    void login(String error){
        ++gen;inLibrary=false;demo=false;items.clear();rows.clear();seen.clear();root.removeAllViews();
        grid=null;adapter=null;manager=null;
        int left=Gravity.LEFT|Gravity.TOP;
        FrameLayout art=new FrameLayout(this);
        root.addView(art,at(528,-1,left,0,0));
        if(samples.length>0){
            ImageView hero=new ImageView(this);hero.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.addView(hero,new FrameLayout.LayoutParams(-1,-1));
            pictures.load(hero,sample(0,false),null,true,null,null);
        }
        View shade=new View(this);shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xb0080b10,0x99080b10,0xc0080b10}));art.addView(shade,new FrameLayout.LayoutParams(-1,-1));
        ImageView symbol=new ImageView(this);symbol.setImageResource(R.drawable.mark);
        art.addView(symbol,at(89,89,Gravity.CENTER,0,-25));
        ImageView wordmark=new ImageView(this);wordmark.setImageResource(R.drawable.wordmark);
        wordmark.setContentDescription(getString(R.string.app_name));
        art.addView(wordmark,at(69,32,Gravity.CENTER,0,48));
        FrameLayout panel=new FrameLayout(this);root.addView(panel,at(316,393,Gravity.RIGHT|Gravity.CENTER_VERTICAL,58,0));
        panel.addView(text("飞牛地址",14,WHITE,false),at(-1,21,left,0,0));
        panel.addView(text("账号",14,WHITE,false),at(-1,21,left,0,82));
        panel.addView(text("密码",14,WHITE,false),at(-1,21,left,0,164));
        EditText server=input("例如 https://nas.example.com",prefs.getString("server",""),InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI,EditorInfo.IME_ACTION_NEXT);
        EditText user=input("","",InputType.TYPE_CLASS_TEXT,EditorInfo.IME_ACTION_NEXT);
        EditText secret=input("","",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD,EditorInfo.IME_ACTION_DONE);
        secret.setTransformationMethod(PasswordTransformationMethod.getInstance());
        panel.addView(server,at(-1,38,left,0,25));panel.addView(user,at(-1,38,left,0,107));panel.addView(secret,at(-1,38,left,0,189));
        TextView status=text(error,12,0xffffbb94,false);status.setSingleLine(false);status.setMaxLines(2);
        panel.addView(status,at(-1,38,left,0,229));
        TextView connect=button("登录",true,()->{});panel.addView(connect,at(-1,39,left,0,271));
        TextView preview=button("体验风景影集",false,()->library(true));panel.addView(preview,at(-1,39,left,0,321));
        if(samples.length==0)preview.setVisibility(View.GONE);
        TextView note=text("只读访问  ·  HTTP 仅限可信家庭网络",11,MUTED,false);
        note.setSingleLine(false);note.setGravity(Gravity.CENTER);panel.addView(note,at(-1,24,left,0,369));
        View[] inputs={server,user,secret,connect,preview};
        for(int i=0;i<inputs.length;i++){
            inputs[i].setNextFocusDownId(inputs[Math.min(i+1,inputs.length-1)].getId());
            inputs[i].setNextFocusUpId(inputs[Math.max(i-1,0)].getId());
        }
        secret.setOnEditorActionListener((t,a,e)->{if(a==EditorInfo.IME_ACTION_DONE){connect.requestFocus();hideKeyboard();return true;}return false;});
        connect.setOnClickListener(b->{
            hideKeyboard();
            String name=user.getText().toString().trim(),pw=secret.getText().toString();
            if(name.isEmpty()||pw.isEmpty()){status.setText("请填写飞牛账号和密码");return;}
            final Session s;
            try{s=new Session(this,server.getText().toString());}
            catch(Exception e){status.setText("请填写内网 IP 和端口，或使用 HTTPS 地址");return;}
            String id=prefs.getString("did",UUID.randomUUID().toString().replace("-",""));prefs.edit().putString("did",id).apply();
            int v=++gen;status.setText("");connect.setText("正在连接…");connect.setEnabled(false);
            work.execute(()->{
                try{
                    FnLogin.login(s.client,s.origin,name,pw,id);
                    ui.post(()->{
                        if(v!=gen){s.close(false);return;}
                        secret.setText("");session=s;
                        work.execute(()->{if(!s.remember())ui.post(()->{if(session==s)toast("本机无法保存会话，退出后需重新登录");});});
                        library(false);
                    });
                }catch(Exception e){
                    s.close(false);ui.post(()->{if(v==gen){connect.setEnabled(true);connect.setText("登录");status.setText(message(e));connect.requestFocus();}});
                }
            });
        });
        user.requestFocus();
        server.setOnEditorActionListener((t,a,e)->{if(a==EditorInfo.IME_ACTION_NEXT){user.requestFocus();return true;}return false;});
        user.setOnEditorActionListener((t,a,e)->{if(a==EditorInfo.IME_ACTION_NEXT){secret.requestFocus();return true;}return false;});
    }
    void hideKeyboard(){((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(root.getWindowToken(),0);}
    void toast(String value){Toast.makeText(this,value,Toast.LENGTH_SHORT).show();}
    String message(Exception e){
        String s=e.getMessage();
        return e instanceof IOException&&s!=null&&s.matches("^[\\u4e00-\\u9fa5].*")?s:"连接失败，请检查网络、飞牛地址及相册权限";
    }
    TextView[] rail=new TextView[4],tools=new TextView[4];
    FrameLayout navigation;
    boolean expanded,playAfterLoad;
    int columns(){return isAlbums()?5:prefs.getInt("columns",7);}
    Drawable glyph(int id,int color,int size){
        Drawable icon=getDrawable(id).mutate();icon.setTint(color);icon.setBounds(0,0,d(size),d(size));return icon;
    }
    TextView tool(String label,int icon,Runnable action){
        TextView t=text("",13,WHITE,false);t.setContentDescription(label);
        t.setFocusable(true);t.setDefaultFocusHighlightEnabled(false);t.setGravity(Gravity.CENTER);
        t.setId(View.generateViewId());t.setOnClickListener(v->action.run());
        t.setOnFocusChangeListener((v,f)->{
            t.setTextColor(f?BG:WHITE);t.setBackground(box(f?WHITE:FIELD,19,0,0));
            if(icon==0){
                t.setPadding(d(13),0,d(9),0);t.setCompoundDrawables(null,null,glyph(R.drawable.down,f?BG:WHITE,15),null);
            }else{
                t.setPadding(d(9),0,0,0);t.setCompoundDrawables(glyph(icon,f?BG:WHITE,18),null,null,null);
            }
        });t.getOnFocusChangeListener().onFocusChange(t,false);return t;
    }
    void library(boolean offline){
        hideKeyboard();inLibrary=true;demo=offline;mine=false;album=null;albumPos=0;lastBack=0;expanded=false;
        root.removeAllViews();int left=Gravity.LEFT|Gravity.TOP;
        tools[0]=tool("浏览位置",0,this::chooseSection);
        tools[1]=tool("幻灯播放",R.drawable.play,()->{
            if(items.isEmpty()){toast("当前没有可播放的照片");return;}
            if(isAlbums()){albumPos=selected;album=items.get(selected);show(tab,0,true);playAfterLoad=true;return;}
            openViewer(selected);slide=true;info();ui.postDelayed(advance,prefs.getInt("delay",5)*1000L);
        });
        tools[2]=tool("调整每行数量",R.drawable.density,()->{
            if(isAlbums())return;
            prefs.edit().putInt("columns",columns()==7?5:7).apply();
            manager.setSpanCount(columns());adapter.notifyDataSetChanged();
            manager.scrollToPositionWithOffset(selected==0?0:rows.indexOf(selected),0);
        });
        tools[3]=tool("刷新",R.drawable.sync,()->show(tab,0,true));
        for(int i=0;i<4;i++){
            TextView t=tools[i];final int which=i;
            root.addView(t,at(i==0?119:36,36,left,i==0?79:209+48*(i-1),30));
            t.setOnKeyListener((v,k,e)->{
                if(e.getAction()!=ACTION_DOWN)return false;
                if(k==KEYCODE_DPAD_DOWN){toGrid();return true;}
                if(k==KEYCODE_DPAD_LEFT||k==KEYCODE_DPAD_RIGHT){
                    int delta=k==KEYCODE_DPAD_LEFT?-1:1;
                    int next=which+delta;if(next==2&&isAlbums())next+=delta;
                    if(next==0&&tab==SHARED)shareTabs[1].requestFocus();
                    else if(next<0)rail[tab].requestFocus();else if(next<4)tools[next].requestFocus();
                    return true;
                }
                return false;
            });
        }
        for(int i=0;i<2;i++){
            final int index=i;
            TextView b=shareTabs[i]=text(i==0?"与我共享":"我的共享",14,WHITE,false);
            b.setId(View.generateViewId());b.setGravity(Gravity.CENTER);b.setFocusable(true);
            b.setDefaultFocusHighlightEnabled(false);b.setVisibility(View.GONE);
            b.setOnFocusChangeListener((v,has)->styleShareTabs());
            b.setOnClickListener(v->{
                if(mine==(index==1)&&album==null){toGrid();return;}
                mine=index==1;album=null;show(SHARED,0,false);
            });
            b.setOnKeyListener((v,key,event)->{
                if(event.getAction()!=ACTION_DOWN)return false;
                if(key==KEYCODE_DPAD_LEFT){(index==0?rail[SHARED]:shareTabs[0]).requestFocus();return true;}
                if(key==KEYCODE_DPAD_RIGHT){(index==0?shareTabs[1]:tools[1]).requestFocus();return true;}
                if(key==KEYCODE_DPAD_DOWN){if(mine!=(index==1)){mine=index==1;album=null;show(SHARED,0,true);}else toGrid();return true;}
                return false;
            });
            root.addView(b,at(100,36,left,79+i*105,30));
        }
        subtitle=text("",13,MUTED,false);root.addView(subtitle,at(460,36,left,362,30));
        ImageView logo=new ImageView(this);logo.setImageResource(R.drawable.mark);
        root.addView(logo,at(39,39,Gravity.RIGHT|Gravity.TOP,33,28));
        grid=new RecyclerView(this);grid.setItemAnimator(null);grid.setHasFixedSize(true);
        grid.setPadding(d(79),0,d(34),d(32));grid.setClipToPadding(true);grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        grid.setFocusable(false);grid.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        manager=new GridLayoutManager(this,7);
        manager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup(){
            public int getSpanSize(int pos){return rows.get(pos) instanceof String?manager.getSpanCount():1;}
        });
        grid.setLayoutManager(manager);adapter=new GridAdapter();grid.setAdapter(adapter);
        root.addView(grid,at(-1,-1,left,0,81));
        empty=text("",16,MUTED,false);empty.setGravity(Gravity.CENTER);empty.setSingleLine(false);
        root.addView(empty,at(650,60,Gravity.CENTER,0,0));
        retry=button("重新加载",true,()->{if(items.isEmpty())show(tab,0,true);else{retry.setVisibility(View.GONE);focus(selected);loadPage(false);}});
        root.addView(retry,at(145,38,Gravity.CENTER_HORIZONTAL|Gravity.TOP,0,321));
        retry.setOnKeyListener((v,k,e)->{if(k==KEYCODE_DPAD_LEFT&&e.getAction()==ACTION_DOWN){rail[tab].requestFocus();return true;}return false;});
        navigation=new FrameLayout(this);navigation.setElevation(d(0));
        root.addView(navigation,at(67,-1,left,0,0));
        for(int i=0;i<rail.length;i++){
            final int ix=i;TextView b=text("",15,WHITE,false);rail[i]=b;
            b.setId(View.generateViewId());b.setFocusable(true);b.setDefaultFocusHighlightEnabled(false);
            b.setContentDescription(new String[]{"照片","相册","共享","设置"}[i]);
            b.setOnClickListener(v->{
                if(ix==SETTINGS){settings();return;}
                if(tab==ix&&album==null){toGrid();return;}
                album=null;show(ix,0,ix!=SHARED);
            });
            b.setOnFocusChangeListener((v,f)->{if(f)styleTabs();else v.post(()->{if(inLibrary)styleTabs();});});
            b.setOnKeyListener((v,k,e)->{
                if(e.getAction()!=ACTION_DOWN)return false;
                if(k==KEYCODE_DPAD_RIGHT){
                    if(ix<SETTINGS&&(tab!=ix||album!=null)){album=null;show(ix,0,ix!=SHARED);}
                    else toGrid();return true;
                }
                if(k==KEYCODE_DPAD_UP||k==KEYCODE_DPAD_DOWN){
                    int target=ix+(k==KEYCODE_DPAD_UP?-1:1);
                    if(target>=0&&target<rail.length)rail[target].requestFocus();
                    else if(target<0)topChoice().requestFocus();return true;
                }return false;
            });
            navigation.addView(b,at(36,36,left,15,153+i*46));
        }
        show(0,0,true);
    }
    TextView topChoice(){return tab==SHARED?shareTabs[mine?1:0]:tools[0];}
    void styleShareTabs(){
        for(int i=0;i<shareTabs.length;i++){
            TextView t=shareTabs[i];if(t==null)continue;
            boolean active=(i==1)==mine;
            t.setBackground(box(t.hasFocus()?WHITE:active?0xff353535:0,18,0,0));
            t.setTextColor(t.hasFocus()?BG:active?WHITE:MUTED);
            t.setSelected(active);
        }
    }
    void updateToolbar(){
        boolean shared=tab==SHARED;
        tools[0].setVisibility(shared?View.GONE:View.VISIBLE);
        tools[0].setText(demo?"风景影集":tab==1?"相册":"全部照片");
        for(TextView t:shareTabs)t.setVisibility(shared?View.VISIBLE:View.GONE);
        tools[2].setVisibility(isAlbums()?View.GONE:View.VISIBLE);
        for(int i=1;i<4;i++)tools[i].setTranslationX(d((shared?86:0)-(i==3&&isAlbums()?48:0)));
        subtitle.setTranslationX(d((shared?86:0)-(isAlbums()?48:0)));subtitle.setText("");
        topChoice().requestFocus();styleShareTabs();styleTabs();
    }
    void toGrid(){if(retry.isShown())retry.requestFocus();else if(items.isEmpty())topChoice().requestFocus();else focus(selected);}
    static final String[] COLOR_MODES={"标准","跟随缩略图（保留原生 HDR）","跟随缩略图（HDR 转 SDR）"};
    int videoColor(){return Math.max(0,Math.min(2,prefs.getInt("videoColor",1)));}
    void settings(){
        new AlertDialog.Builder(this).setTitle(R.string.app_name).setItems(new String[]{
            "幻灯片间隔    "+prefs.getInt("delay",5)+" 秒","视频色彩    "+COLOR_MODES[videoColor()],demo?"退出体验":"退出登录","返回"},
            (dialog,which)->{
                if(which==0)new AlertDialog.Builder(this).setTitle("幻灯片间隔")
                    .setItems(new String[]{"3 秒","5 秒","10 秒","15 秒"},(dlg,index)->{
                        prefs.edit().putInt("delay",new int[]{3,5,10,15}[index]).apply();
                    }).show();
                if(which==1)new AlertDialog.Builder(this).setTitle("视频色彩")
                    .setSingleChoiceItems(COLOR_MODES,videoColor(),(dlg,index)->{
                        prefs.edit().putInt("videoColor",index).apply();dlg.dismiss();
                    }).show();
                if(which==2)confirmLogout();
            }).show();
    }
    void chooseSection(){
        new AlertDialog.Builder(this).setTitle(demo?"风景影集":"飞牛相册").setItems(new String[]{"全部照片","我的相册","与我共享","我的共享","设置"},
            (dlg,which)->{if(which==4)settings();else{album=null;mine=which==3;show(Math.min(which,SHARED),0,true);}}).show();
    }
    void styleTabs(){
        if(navigation==null||!inLibrary)return;
        expanded=navigation.hasFocus();
        navigation.getLayoutParams().width=d(expanded?211:67);navigation.setBackgroundColor(expanded?0xff161616:0xff121212);
        navigation.requestLayout();
        int[] icons={R.drawable.photos,R.drawable.albums,R.drawable.shared,R.drawable.settings};
        for(int i=0;i<rail.length;i++){
            TextView b=rail[i];if(b==null)continue;boolean f=b.hasFocus();
            b.getLayoutParams().width=d(expanded?181:36);b.setText(expanded?b.getContentDescription():"");
            b.setPadding(d(9),0,0,0);b.setCompoundDrawablePadding(d(19));
            b.setCompoundDrawables(glyph(icons[i],f?BG:WHITE,18),null,null,null);
            b.setBackground(box(f?WHITE:i==tab?FIELD:0,expanded?5:18,0,0));
            b.setTextColor(f?BG:WHITE);b.requestLayout();
        }
    }
    void confirmLogout(){
        if(demo){logout("");return;}
        new AlertDialog.Builder(this).setTitle("退出飞牛相册？").setMessage("这台电视将清除本地登录会话。")
            .setPositiveButton("退出",(dlg,which)->logout("")).setNegativeButton("取消",null).show();
    }
    void logout(String why){
        if(viewer!=null)closeViewer();
        if(session!=null)session.close(true);session=null;pictures.stop();pictures=new Pictures(this);login(why);
    }
    void show(int ix,int pos,boolean enter){
        if(!demo&&(tab==SHARED||ix==SHARED)){pictures.stop();pictures=new Pictures(this);}
        ++gen;playAfterLoad=false;tab=ix;selected=pos;loading=false;more=true;offset=0;
        items.clear();rows.clear();seen.clear();manager.setSpanCount(columns());
        adapter.notifyDataSetChanged();grid.scrollToPosition(0);
        updateToolbar();empty.setVisibility(View.VISIBLE);empty.setText("正在读取…");retry.setVisibility(View.GONE);
        loadPage(enter);
    }
    boolean isAlbums(){return tab!=0&&album==null;}
    List<Item> demoItems(boolean folders,Item source,boolean shared,boolean sent){
        List<Item> a=new ArrayList<>();
        if(folders){
            for(int i=shared&&sent?8:0;i<Math.min(samples.length,shared&&!sent?8:16);i+=4){
                Item x=sample(i,true);
                a.add(shared?new Item(x.id,x.title,0,true,false,(sent?"已共享":i==0?"来自小溪":"来自阿远")+"  ·  4 张",null):x);
            }
        }
        else{
            int start=source==null?0:Arrays.asList(samples).indexOf(source.id);
            for(int i=start;i<(source==null?samples.length:Math.min(samples.length,start+4));i++)a.add(sample(i,false));
        }return a;
    }
    String date(long when,String fmt){return when<=0?"未标注日期":new SimpleDateFormat(fmt,Locale.SIMPLIFIED_CHINESE).format(new Date(when));}
    void loadPage(boolean enter){
        if(loading||!more)return;
        loading=true;int version=gen,start=offset;
        Session s=session;boolean folders=isAlbums(),offline=demo,shared=tab==SHARED,sent=mine;Item source=album;
        work.execute(()->{
            try {
                List<Item> page;
                if(offline)page=demoItems(folders,source,shared,sent);
                else if(shared)page=folders?s.api.sharedAlbums(sent,start,PAGE):s.api.sharedPhotos(source,start,PAGE);
                else page=folders?s.api.albums():s.api.photos(source==null?null:source.id,start,PAGE);
                ui.post(()->{
                    if(gen!=version)return;
                    loading=false;more=(!folders||shared)&&!offline&&page.size()>=PAGE;offset+=page.size();
                    int before=rows.size();String last=items.isEmpty()?null:date(items.get(items.size()-1).epochMillis,"yyyy年M月d日   ·   EEEE");
                    for(Item it:page){
                        if(!seen.add(it.id))continue;
                        if(items.isEmpty()&&(folders||source!=null))rows.add(folders?(shared?"共享相册":"我的相册"):source.title);
                        if(!folders&&source==null){
                            String label=date(it.epochMillis,"yyyy年M月d日   ·   EEEE");
                            if(!label.equals(last))rows.add(label);last=label;
                        }
                        rows.add(items.size());items.add(it);
                    }
                    if(rows.size()==before)more=false;
                    if(items.isEmpty()){playAfterLoad=false;empty.setText(folders?(shared?(sent?"你还没有共享相册":"还没有人与你共享相册"):"还没有相册"):"这里还没有照片");return;}
                    empty.setVisibility(View.GONE);retry.setVisibility(View.GONE);
                    adapter.notifyItemRangeInserted(before,rows.size()-before);
                    if(offline&&shared)subtitle.setText("风景影集 · 演示");
                    else if(!offline&&!more)subtitle.setText(items.size()+(folders?" 个相册":" 项"));
                    if(enter&&folders&&shared&&more&&selected>=items.size()){loadPage(true);return;}
                    if(playAfterLoad){playAfterLoad=false;openViewer(0);slide=true;info();ui.postDelayed(advance,prefs.getInt("delay",5)*1000L);}
                    else if(enter)focus(Math.min(selected,items.size()-1));
                    if(slide&&viewer!=null&&!page.isEmpty()&&viewPos==start-1) {ui.removeCallbacks(advance);ui.postDelayed(advance,1000);}
                });
            }catch(Exception e){
                ui.post(()->{
                    if(gen!=version)return;loading=false;
                    if(e instanceof FnApi.AuthExpired){logout(message(e));return;}
                    if(shared&&e instanceof FnApi.ShareUnavailable){
                        if(viewer!=null)closeViewer();
                        ++gen;more=false;playAfterLoad=false;items.clear();rows.clear();seen.clear();
                        adapter.notifyDataSetChanged();pictures.stop();pictures=new Pictures(this);
                        subtitle.setText("");empty.setVisibility(View.VISIBLE);empty.setText("共享已取消或当前账号无权查看");
                        retry.setVisibility(View.GONE);topChoice().requestFocus();return;
                    }
                    if(items.isEmpty()){empty.setText(message(e));retry.setVisibility(View.VISIBLE);retry.requestFocus();}
                    else{toast("后续照片加载失败，请按下键重试");if(slide)toggleSlide();}
                });
            }
        });
    }
    void focus(int index){
        if(index<0||index>=items.size()||grid==null)return;
        int pos=rows.indexOf(index);int v=gen;RecyclerView g=grid;
        View target=manager.findViewByPosition(pos);
        if(target!=null&&target.isShown()&&target.requestFocus())return;
        if(index==0)manager.scrollToPositionWithOffset(0,0);else g.scrollToPosition(pos);
        g.postOnAnimation(new Runnable(){int attempts;
            public void run(){
                if(gen!=v||viewer!=null)return;
                View t=manager.findViewByPosition(pos);if(t!=null&&t.requestFocus())return;if(++attempts<8)g.postOnAnimation(this);
            }
        });
    }
    int rowStart(int pos){
        int i=pos;while(i>0&&rows.get(i-1) instanceof Integer)i--;
        return pos-(pos-i)%manager.getSpanCount();
    }
    boolean navigate(int pos,int key){
        if(pos<0||pos>=rows.size()||!(rows.get(pos) instanceof Integer))return false;
        int start=rowStart(pos),n=manager.getSpanCount(),col=pos-start,dest=-1;
        if(key==KEYCODE_DPAD_LEFT||key==KEYCODE_DPAD_RIGHT){
            if(col==0&&key==KEYCODE_DPAD_LEFT){rail[tab].requestFocus();return true;}
            int p=pos+(key==KEYCODE_DPAD_LEFT?-1:1);
            if(p>=start&&p<start+n&&p<rows.size()&&rows.get(p) instanceof Integer)dest=p;
        }else if(key==KEYCODE_DPAD_UP){
            int end=start-1;while(end>=0&&rows.get(end) instanceof String)end--;
            if(end<0){topChoice().requestFocus();return true;}
            dest=Math.min(rowStart(end)+col,end);
        }else if(key==KEYCODE_DPAD_DOWN){
            int next=pos+1;while(next<rows.size()&&rows.get(next) instanceof Integer&&next<start+n)next++;
            while(next<rows.size()&&rows.get(next) instanceof String)next++;
            if(next>=rows.size()){if(more)loadPage(false);return true;}
            dest=next;while(dest+1<rows.size()&&dest<next+col&&rows.get(dest+1) instanceof Integer)dest++;
        }else return false;
        if(dest>=0)focus((Integer)rows.get(dest));return true;
    }
    class Holder extends RecyclerView.ViewHolder{
        ImageView pic;TextView label,detail;FrameLayout frame;
        Holder(View item){super(item);}
    }
    class GridAdapter extends RecyclerView.Adapter<Holder>{
        public int getItemCount(){return rows.size();}
        public int getItemViewType(int p){return rows.get(p) instanceof String?0:isAlbums()?2:1;}
        public Holder onCreateViewHolder(ViewGroup parent,int type){
            if(type==0){
                TextView t=text("",isAlbums()?21:13,WHITE,false);t.setPadding(d(6),0,0,0);
                t.setLayoutParams(new RecyclerView.LayoutParams(-1,d(isAlbums()?58:42)));return new Holder(t);
            }
            FrameLayout cell=new FrameLayout(MainActivity.this);cell.setFocusable(true);cell.setClickable(true);cell.setDefaultFocusHighlightEnabled(false);
            cell.setLayoutParams(new RecyclerView.LayoutParams(-1,d(type==2?213:847f/columns())));
            Holder h=new Holder(cell);FrameLayout frame=new FrameLayout(MainActivity.this);h.frame=frame;
            FrameLayout.LayoutParams f=new FrameLayout.LayoutParams(-1,-1);f.setMargins(d(1),d(1),d(1),d(type==2?48:1));cell.addView(frame,f);
            ImageView pic=new ImageView(MainActivity.this);h.pic=pic;pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
            pic.setBackground(box(FIELD,3,0,0));pic.setClipToOutline(true);
            FrameLayout.LayoutParams fp=new FrameLayout.LayoutParams(-1,-1);fp.setMargins(d(5),d(5),d(5),d(5));frame.addView(pic,fp);
            if(type==2){
                h.label=text("",14,WHITE,false);cell.addView(h.label,at(155,21,Gravity.LEFT|Gravity.BOTTOM,5,21));
                h.detail=text("",11,MUTED,false);cell.addView(h.detail,at(155,19,Gravity.LEFT|Gravity.BOTTOM,5,2));
            }else{
                h.label=text("",11,WHITE,false);h.label.setBackground(box(0xab000000,4,0,0));h.label.setPadding(d(6),0,d(6),0);
                frame.addView(h.label,at(-2,20,Gravity.RIGHT|Gravity.BOTTOM,10,10));
            }
            cell.setOnFocusChangeListener((v,focused)->{
                frame.setBackground(focused?box(0,6,2,WHITE):null);
                int pos=h.getBindingAdapterPosition();
                if(focused&&pos>=0&&pos<rows.size()&&rows.get(pos) instanceof Integer){
                    selected=(Integer)rows.get(pos);if(selected>=items.size()-15&&more)loadPage(false);
                }
            });
            cell.setOnKeyListener((v,key,event)->event.getAction()==ACTION_DOWN&&navigate(h.getBindingAdapterPosition(),key));
            cell.setOnClickListener(v->{
                int pos=h.getBindingAdapterPosition();if(pos<0||pos>=rows.size())return;
                selected=(Integer)rows.get(pos);Item it=items.get(selected);
                if(it.album){albumPos=selected;album=it;show(tab,0,true);}
                else {openViewer(selected);if(it.video)startVideo();}
            });return h;
        }
        public void onViewRecycled(Holder h){if(h.pic!=null){h.pic.setTag(null);h.pic.setImageDrawable(null);}}
        public void onBindViewHolder(Holder h,int pos){
            if(rows.get(pos) instanceof String){TextView title=(TextView)h.itemView;title.setTextSize(0,d(isAlbums()?21:13));title.getLayoutParams().height=d(isAlbums()?58:42);title.setText((String)rows.get(pos));return;}
            h.itemView.getLayoutParams().height=d(isAlbums()?213:847f/columns());
            Item it=items.get((Integer)rows.get(pos));h.itemView.setContentDescription(it.title);
            if(it.album){h.label.setText(it.title);h.detail.setText(it.subtitle);}
            else{h.label.setVisibility(it.playable()?View.VISIBLE:View.GONE);h.label.setText(it.live()?"◎  实况":"▶  "+(it.subtitle.isEmpty()?"视频":it.subtitle));}
            h.frame.setBackground(h.itemView.hasFocus()?box(0,6,2,WHITE):null);
            pictures.load(h.pic,it,session,false,null,()->{if(!it.album){h.label.setVisibility(View.VISIBLE);h.label.setText("暂无预览");}else h.pic.setImageResource(R.drawable.albums);});
        }
    }
    void openViewer(int pos){
        viewer=new FrameLayout(this);viewer.setElevation(d(6));viewer.setBackgroundColor(Color.BLACK);viewer.setFocusable(true);viewer.setDefaultFocusHighlightEnabled(false);
        root.addView(viewer,new FrameLayout.LayoutParams(-1,-1));viewer.requestFocus();
        big=new ImageView(this);big.setScaleType(ImageView.ScaleType.FIT_CENTER);viewer.addView(big,new FrameLayout.LayoutParams(-1,-1));
        caption=text("",14,WHITE,true);hint=text("",12,WHITE,false);issue=text("",14,WHITE,false);
        for(TextView t:new TextView[]{caption,hint,issue}){
            t.setBackground(box(0xb2101418,8,0,0));t.setPadding(d(13),0,d(13),0);
        }
        caption.setMaxWidth(d(435));viewer.addView(caption,at(-2,34,Gravity.BOTTOM|Gravity.LEFT,34,24));
        viewer.addView(hint,at(-2,34,Gravity.BOTTOM|Gravity.RIGHT,34,24));
        viewer.addView(issue,at(-2,38,Gravity.CENTER,0,0));viewer.setOnClickListener(v->toggleSlide());
        render(pos);
    }
    void info(){
        Item it=items.get(viewPos);
        caption.setText((viewPos+1)+(more?"":" / "+items.size())+"     "+date(it.epochMillis,"yyyy年M月d日")+(demo?"":"     "+it.title));
        hint.setText(slide?"确定  暂停幻灯片":it.playable()?"← →  切换    ↑  旋转    确定  播放 / 暂停    返回  退出":"← →  切换      确定  幻灯播放      返回  退出");
        caption.setVisibility(View.VISIBLE);hint.setVisibility(View.VISIBLE);ui.removeCallbacks(hideInfo);ui.postDelayed(hideInfo,3400);
    }
    void render(int p){
        stopVideo();int request=++viewGen;ui.removeCallbacks(advance);viewPos=p;Item it=items.get(p);info();
        issue.setText("加载中…");issue.setVisibility(View.GONE);big.setVisibility(View.VISIBLE);
        ui.postDelayed(()->{if(request==viewGen&&issue!=null&&issue.getText().toString().equals("加载中…"))issue.setVisibility(View.VISIBLE);},650);
        pictures.load(big,it,session,true,()->{
            if(request!=viewGen)return;issue.setText("");issue.setVisibility(View.GONE);
            if(it.video&&!slide)videoPrompt("▶  按确定播放");
            if(it.live()&&!slide){hint.setText("◎  实况    确定  播放实况    返回  退出");hint.setVisibility(View.VISIBLE);ui.removeCallbacks(hideInfo);}
            if(slide)ui.postDelayed(advance,prefs.getInt("delay",5)*1000L);
        },()->{
            if(request!=viewGen)return;issue.setText(it.playable()?"按确定播放":"无法加载大图，按上键重试");issue.setVisibility(View.VISIBLE);
            if(slide)ui.postDelayed(advance,3500);
        });
        if(p>=items.size()-10&&more)loadPage(false);
    }
    void move(int delta){
        int next=viewPos+delta;
        if(next>=items.size()&&more){loadPage(false);if(slide)ui.postDelayed(advance,1200);return;}
        if(next>=items.size())next=0;if(next<0)next=more?0:items.size()-1;
        render(next);
    }
    void stopVideo(){
        preparingVideo=false;playWhenReady=false;
        if(video!=null){video.stopPlayback();if(viewer!=null)viewer.removeView(video);video=null;}
    }
    void videoPrompt(String text){
        issue.setText(text);issue.setVisibility(View.VISIBLE);
    }
    void setPlaying(boolean play){
        playWhenReady=play;
        if(preparingVideo)return;
        if(video==null){if(play)startVideo();return;}
        if(play){issue.setVisibility(View.GONE);video.start();}
        else{video.pause();videoPrompt("已暂停  ·  按确定继续");}
        info();
    }
    void toggleSlide(){
        if(viewer==null)return;ui.removeCallbacks(advance);
        if(items.get(viewPos).playable()&&!slide){
            setPlaying(!playWhenReady);return;
        }
        slide=!slide;info();if(slide)ui.postDelayed(advance,prefs.getInt("delay",5)*1000L);
    }
    String angleKey(Item it){
        return "angle-gpu:"+UUID.nameUUIDFromBytes((session.origin+"|"+it.id+"|"+it.raw.optString("photoUUID")+"|"+it.epochMillis).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    void startVideo(){
        if(preparingVideo||video!=null||viewer==null)return;
        preparingVideo=playWhenReady=true;
        Item it=items.get(viewPos);int request=++viewGen;Session s=session;
        issue.setText("正在打开视频…");issue.setVisibility(View.VISIBLE);info();
        work.execute(()->{
            try{
                MotionSource motion=s.api.motionSource(it);
                String url=motion==null?s.api.videoUrl(it):null;
                Map<String,String> headers=motion==null?s.api.videoHeaders(it):null;
                VideoSignal signal=it.video&&url!=null?VideoSignal.read(s.client,url):VideoSignal.UNKNOWN;
                ui.post(()->{
                    if(viewGen!=request||viewer==null){if(motion!=null)motion.close();return;}
                    Bitmap cover=pictures.preview(it);
                    video=new MovieSurface(this,url,headers,motion,cover,prefs.getInt(angleKey(it),-1),signal,it.video?videoColor():0,new MovieSurface.Events(){
                    public void prepared(){if(request==viewGen&&video!=null){
                        preparingVideo=false;big.setVisibility(View.GONE);setPlaying(playWhenReady);
                    }}
                    public void error(int a,int b){if(request==viewGen){
                        ++viewGen;stopVideo();big.setVisibility(View.VISIBLE);viewer.requestFocus();
                        videoPrompt("视频无法播放（"+a+" / "+b+"）  ·  按确定重试");
                    }}
                    public void ended(){if(request==viewGen){
                        ++viewGen;stopVideo();big.setVisibility(View.VISIBLE);viewer.requestFocus();
                        issue.setVisibility(View.GONE);info();
                        if(!it.live())videoPrompt("播放结束  ·  按确定重播");
                    }}
                    });
                    viewer.addView(video,0,at(-1,-1,Gravity.CENTER,0,0));viewer.requestFocus();
                });
            }catch(Exception e){ui.post(()->{if(request==viewGen){stopVideo();videoPrompt("视频地址暂不可用  ·  按确定重试");}});}
        });
    }
    void closeViewer(){
        ++viewGen;slide=false;ui.removeCallbacks(advance);ui.removeCallbacks(hideInfo);stopVideo();
        big.setTag(null);big.setImageDrawable(null);root.removeView(viewer);viewer=null;big=null;caption=null;hint=null;issue=null;
        focus(viewPos);
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        int k=e.getKeyCode();
        if(inLibrary&&viewer==null&&grid!=null&&grid.hasFocus()&&!isAlbums()
                &&(k==KEYCODE_MEDIA_PLAY||k==KEYCODE_MEDIA_PLAY_PAUSE)
                &&selected>=0&&selected<items.size()&&items.get(selected).playable()){
            if(e.getAction()==ACTION_DOWN&&e.getRepeatCount()==0){openViewer(selected);startVideo();}
            return true;
        }
        if(inLibrary&&viewer==null&&grid!=null&&grid.hasFocus()&&(k==KEYCODE_PAGE_DOWN||k==KEYCODE_PAGE_UP||k==KEYCODE_CHANNEL_UP||k==KEYCODE_CHANNEL_DOWN)){
            if(e.getAction()==ACTION_DOWN){
                int direction=(k==KEYCODE_PAGE_DOWN||k==KEYCODE_CHANNEL_DOWN)?1:-1;
                int next=Math.max(0,Math.min(items.size()-1,selected+direction*(isAlbums()?8:15)));
                if(next==selected&&more&&direction>0)loadPage(false);else focus(next);
            }
            return true;
        }
        if(viewer!=null){
            boolean down=e.getAction()==ACTION_DOWN;
            switch(k){
                case KEYCODE_DPAD_LEFT:case KEYCODE_DPAD_RIGHT:
                    if(down){slide=false;move(k==KEYCODE_DPAD_LEFT?-1:1);}return true;
                case KEYCODE_MEDIA_PLAY:case KEYCODE_MEDIA_PAUSE:
                    if(down&&e.getRepeatCount()==0){
                        boolean play=k==KEYCODE_MEDIA_PLAY;
                        if(items.get(viewPos).playable()&&!slide)setPlaying(play);
                        else if(play!=slide)toggleSlide();
                    }
                    return true;
                case KEYCODE_DPAD_CENTER:case KEYCODE_ENTER:case KEYCODE_MEDIA_PLAY_PAUSE:case KEYCODE_SPACE:
                    if(down&&e.getRepeatCount()==0)toggleSlide();return true;
                case KEYCODE_DPAD_UP:case KEYCODE_DPAD_DOWN:case KEYCODE_INFO:
                    if(down&&e.getRepeatCount()==0){
                        if(k==KEYCODE_DPAD_UP&&video!=null&&!preparingVideo){
                            int angle=video.rotate();prefs.edit().putInt(angleKey(items.get(viewPos)),angle).apply();info();
                        }else if(k==KEYCODE_DPAD_UP&&issue.isShown()&&video==null&&!preparingVideo)render(viewPos);
                        else info();
                    }return true;
                case KEYCODE_BACK:if(!down)closeViewer();return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }
    @Override public void onBackPressed(){
        if(viewer!=null){closeViewer();return;}
        if(!inLibrary){finish();return;}
        if(album!=null){album=null;show(tab,albumPos,true);return;}
        if(!navigation.hasFocus()){rail[tab].requestFocus();return;}
        if(demo){logout("");return;}
        long now=SystemClock.elapsedRealtime();
        if(now-lastBack<2200)finish();else{lastBack=now;toast("再按一次返回退出映集");}
    }
    @Override protected void onPause(){
        if(slide){slide=false;ui.removeCallbacks(advance);}
        if(preparingVideo||video!=null)setPlaying(false);
        super.onPause();
    }
    @Override protected void onStop(){
        super.onStop();
        if(viewer!=null&&(video!=null||preparingVideo)){++viewGen;stopVideo();big.setVisibility(View.VISIBLE);videoPrompt("按确定重新播放");}
        if(inLibrary&&!demo&&tab==SHARED&&!isFinishing()){
            if(viewer!=null)closeViewer();
            ++gen;refreshShares=true;items.clear();rows.clear();seen.clear();
            grid.setVisibility(View.INVISIBLE);adapter.notifyDataSetChanged();
            pictures.stop();pictures=new Pictures(this);
        }
    }
    @Override protected void onStart(){
        super.onStart();
        if(refreshShares&&inLibrary&&tab==SHARED){
            refreshShares=false;grid.setVisibility(View.VISIBLE);
            show(SHARED,album==null?selected:0,true);
        }
    }
    @Override protected void onDestroy(){
        gen++;viewGen++;ui.removeCallbacksAndMessages(null);stopVideo();pictures.stop();work.shutdownNow();
        if(session!=null)session.close(false);super.onDestroy();
    }
}
