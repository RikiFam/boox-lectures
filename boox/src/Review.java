package ru.lectures.bridge;

import android.app.Activity;
import android.content.*;
import android.content.res.*;
import android.graphics.*;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.concurrent.Callable;

public class Review extends Activity {
    static final int EDIT=20,PICK_COPY=21;
    static final String PENDING="Снимок пока на телефоне";
    String id;
    File original,base,external;
    byte[] before;
    Bitmap image;
    int turns;
    boolean busy,showPicker,usingCopy;
    private int revision;
    private LinearLayout root,controls;
    private ScrollView scroll;
    private TextView status;
    View preview;
    SeekBar contrast,brightness;
    CheckBox mono;
    Button picker,send,rotate,reset,cancel,other;

    protected void onCreate(Bundle saved){
        super.onCreate(saved);
        id=getIntent().getStringExtra("id");
        original=Files.temp(this,"camera",id);
        base=Files.temp(this,"base",id);
        external=Files.temp(this,"edit",id);
        getWindow().setStatusBarColor(Home.INK);
        getWindow().setNavigationBarColor(Home.INK);
        root=new LinearLayout(this);
        root.setBackgroundColor(Home.PAPER);
        preview=new View(this){
            protected void onDraw(Canvas c){
                c.drawColor(0xff102323);
                if(image!=null)settings().draw(c,image,getWidth(),getHeight());
            }
        };
        preview.setContentDescription("Предпросмотр снимка");
        root.addView(preview);
        scroll=new ScrollView(this);
        controls=new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(18),dp(10),dp(18),dp(14));
        scroll.addView(controls);
        root.addView(scroll);
        LinearLayout row=row();
        status=text("",15);
        row.addView(status,new LinearLayout.LayoutParams(0,-2,1));
        reset=new Button(this,null,android.R.attr.borderlessButtonStyle);
        reset.setText("Сбросить");
        reset.setTextColor(Home.TEAL);
        reset.setAllCaps(false);
        reset.setOnClickListener(v->restore());
        row.addView(reset);
        contrast=level("Контраст",100,100);
        brightness=level("Яркость",100,100);
        row=row();
        mono=new CheckBox(this);
        mono.setText("Чёрно-белый");
        mono.setTextSize(15);
        mono.setTextColor(Home.INK);
        mono.setButtonTintList(ColorStateList.valueOf(Home.TEAL));
        mono.setOnCheckedChangeListener((b,x)->preview.invalidate());
        row.addView(mono,new LinearLayout.LayoutParams(0,-2,1));
        rotate=control(row,"Повернуть 90°",false,1,v->{turns=(turns+1)%4;preview.invalidate();});
        other=control(row(),"Другой редактор…",false,1,v->launchEditor());
        picker=control(row(),"Выбрать сохранённую копию",false,1,v->{
            try{
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),PICK_COPY);
            }catch(ActivityNotFoundException e){notice("Не удалось открыть список файлов");}
        });
        row=row();
        cancel=control(row,"Отмена",false,1,v->finish());
        send=control(row,"Отправить на BOOX",true,2,v->submit());
        send.setTextSize(17);
        if(saved!=null){
            before=saved.getByteArray("before");
            showPicker=saved.getBoolean("picker");
            usingCopy=saved.getBoolean("usingCopy");
            turns=saved.getInt("turns");
            mono.setChecked(saved.getBoolean("mono"));
            contrast.setProgress(saved.getInt("contrast"));
            brightness.setProgress(saved.getInt("brightness"));
        }
        layoutPanels(getResources().getConfiguration());
        setContentView(root);
        File selected=source();
        work("Открываю снимок…","Не удалось открыть снимок. Попробуй «Сбросить».",()->{
            Bitmap b=Photo.read(selected,true);
            return ()->{image=b;preview.invalidate();notice(PENDING);};
        });
    }
    protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);
        b.putInt("turns",turns);
        b.putByteArray("before",before);
        b.putBoolean("picker",showPicker);
        b.putBoolean("usingCopy",usingCopy);
        b.putBoolean("mono",mono.isChecked());
        b.putInt("contrast",contrast.getProgress());
        b.putInt("brightness",brightness.getProgress());
    }
    public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);
        layoutPanels(config);
    }
    private void layoutPanels(Configuration config){
        boolean wide=config.orientation==Configuration.ORIENTATION_LANDSCAPE;
        root.setOrientation(wide?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        preview.setLayoutParams(wide?new LinearLayout.LayoutParams(0,-1,1):new LinearLayout.LayoutParams(-1,0,1));
        scroll.setLayoutParams(wide?new LinearLayout.LayoutParams(dp(Math.min(410,config.screenWidthDp/2)),-1)
            :new LinearLayout.LayoutParams(-1,dp(Math.min(445,config.screenHeightDp*3/5))));
        root.requestLayout();
    }
    private int dp(int d){return Math.round(d*getResources().getDisplayMetrics().density);}
    private LinearLayout row(){
        LinearLayout line=new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        controls.addView(line,new LinearLayout.LayoutParams(-1,-2));
        return line;
    }
    private TextView text(String title,int size){
        TextView t=new TextView(this);
        t.setTextSize(size);t.setTextColor(Home.INK);
        t.setText(title);t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    private Button control(LinearLayout line,String title,boolean primary,int weight,View.OnClickListener tap){
        Button b=Home.action(this,title,primary,tap);
        b.setTextSize(15);
        b.setPadding(dp(6),dp(8),dp(6),dp(8));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,weight);
        p.setMargins(line.getChildCount()==0?0:dp(8),dp(5),0,dp(5));
        line.addView(b,p);
        return b;
    }
    private SeekBar level(String title,int negative,int positive){
        LinearLayout line=row();
        line.addView(text(title,15));
        TextView value=text("0",15);
        value.setGravity(Gravity.END);
        value.setTextColor(Home.TEAL);
        line.addView(value,new LinearLayout.LayoutParams(0,-2,1));
        SeekBar bar=new SeekBar(this);
        bar.setContentDescription(title);
        bar.setMin(-negative);bar.setMax(positive);bar.setProgress(0);
        bar.setThumbTintList(ColorStateList.valueOf(Home.TEAL));
        bar.setProgressTintList(ColorStateList.valueOf(Home.TEAL));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int n,boolean user){
                value.setText((n>0?"+":"")+n);
                preview.invalidate();
            }
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){if(Math.abs(s.getProgress())<=3)s.setProgress(0);}
        });
        controls.addView(bar,new LinearLayout.LayoutParams(-1,dp(44)));
        return bar;
    }
    private Photo settings(){return new Photo(contrast.getProgress(),brightness.getProgress(),turns,mono.isChecked());}
    // A missing cache file must never silently replace the preview with the original.
    private File source(){return usingCopy?base:original;}
    private void notice(String s){
        status.setText(s);
        picker.setVisibility(showPicker?View.VISIBLE:View.GONE);
    }
    private void setBusy(boolean b){
        busy=b;
        for(View v:new View[]{contrast,brightness,mono,other,rotate,reset,send,picker}){
            v.setEnabled(!b && (image!=null || v==picker || v==reset));
            v.setAlpha(v.isEnabled()?1f:0.48f);
        }
        cancel.setEnabled(!b);
    }
    private void work(String progress,String error,Callable<Runnable> job){
        int request=++revision;
        setBusy(true);
        notice(progress);
        Home.IO.execute(()->{
            try{
                Runnable done=job.call();
                runOnUiThread(()->{
                    if(isDestroyed() || isFinishing() || request!=revision)return;
                    done.run();
                    if(request==revision && !isFinishing())setBusy(false);
                });
            }catch(Exception|OutOfMemoryError e){
                runOnUiThread(()->{
                    if(isDestroyed() || isFinishing() || request!=revision)return;
                    notice(error);
                    setBusy(false);
                });
            }
        });
    }
    private void display(Bitmap b){
        turns=0;
        contrast.setProgress(0);brightness.setProgress(0);mono.setChecked(false);
        image=b;
        preview.invalidate();
    }
    private void restore(){
        showPicker=false;
        if(!usingCopy && image!=null){display(image);notice(PENDING);return;}
        work("Возвращаю оригинал…","Не удалось вернуть оригинал",()->{
            Bitmap b=Photo.read(original,true);
            if(base.exists()&&!base.delete())throw new IOException();
            return ()->{usingCopy=false;display(b);notice(PENDING);};
        });
    }
    private void submit(){
        Photo current=settings();
        File selected=source();
        work("Готовлю снимок…","Не удалось подготовить снимок",()->{
            current.write(selected,Files.temp(this,"ready",id));
            return this::confirm;
        });
    }
    void confirm(){setResult(RESULT_OK);finish();}
    private void launchEditor(){
        Photo current=settings();
        File selected=source();
        work("Готовлю копию…","Не удалось создать копию",()->{
            current.write(selected,external);
            byte[] fingerprint;
            try(InputStream in=new FileInputStream(external)){fingerprint=Photo.copy(in,null);}
            return ()->{
                before=fingerprint;
                Uri u=Files.uri(external);
                Intent it=new Intent(Intent.ACTION_EDIT).setDataAndType(u,"image/jpeg").addFlags(Files.GRANTS);
                it.setClipData(ClipData.newRawUri("slide",u));
                try{
                    if(it.resolveActivity(getPackageManager())==null)throw new ActivityNotFoundException();
                    notice(PENDING);
                    startActivityForResult(Intent.createChooser(it,"Открыть копию снимка"),EDIT);
                }catch(ActivityNotFoundException|SecurityException e){
                    external.delete();
                    showPicker=true;
                    notice("Редактор недоступен. Можно выбрать готовую копию.");
                }
            };
        });
    }
    protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=EDIT && request!=PICK_COPY)return;
        if(request==EDIT){
            revokeUriPermission(Files.uri(external),Files.GRANTS);
            showPicker=true;
        }
        if(result!=RESULT_OK){
            if(request==EDIT)external.delete();
            notice("Снимок не изменён. Если копия в галерее, выбери её ниже.");
            return;
        }
        Uri uri=data==null?null:data.getData();
        if(uri==null && data!=null && data.getClipData()!=null && data.getClipData().getItemCount()>0)
            uri=data.getClipData().getItemAt(0).getUri();
        Uri selected=uri;
        work("Проверяю копию…","Не удалось открыть результат. Выбери копию ниже.",()->{
            File temp=Files.temp(this,"import",id);
            try{
                boolean inPlace=request==EDIT && (selected==null || selected.equals(Files.uri(external)));
                if(!inPlace && (selected==null || !"content".equals(selected.getScheme())
                        || Files.AUTH.equals(selected.getAuthority())))throw new IOException();
                byte[] after;
                try(InputStream src=inPlace?new FileInputStream(external):getContentResolver().openInputStream(selected)){
                    after=Photo.copy(src,temp);
                }
                if(request==EDIT && before!=null && MessageDigest.isEqual(before,after))
                    return ()->notice("Изменения не вернулись. Выбери сохранённую копию ниже.");
                Bitmap b=Photo.read(temp,true);
                java.nio.file.Files.move(temp.toPath(),base.toPath(),StandardCopyOption.ATOMIC_MOVE);
                return ()->{usingCopy=true;showPicker=false;display(b);notice("Проверь результат перед отправкой");};
            }finally{
                temp.delete();
                if(request==EDIT)external.delete();
            }
        });
    }
}
