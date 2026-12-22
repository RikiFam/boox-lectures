package ru.lectures.bridge;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.View;
import android.widget.Button;
import java.io.*;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** Test-only. Views are measured off-screen. Hardware, editor and transfer queue are replaced. */
public final class PhotoTest {
    private final Instrumentation test;
    private final Context c;
    private Home home;
    private ParcelStore fake;
    private byte[] original,edited;
    private int editorMode;
    private volatile String problem;
    PhotoTest(Instrumentation test){this.test=test;c=test.getTargetContext();}

    private byte[] chart(int width,int height,int bg) throws Exception {
        Bitmap b=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(b);
        canvas.drawColor(bg);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.rgb(13,93,76));
        canvas.drawRect(0,0,width,height*.3f,p);
        p.setColor(Color.WHITE);
        p.setTextSize(width/15f);
        canvas.drawText("Лекции   /   Проверка",width*.06f,height*.2f,p);
        p.setColor(Color.rgb(226,148,65));
        canvas.drawCircle(width*.7f,height*.65f,height*.18f,p);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG,96,bytes);b.recycle();
        return bytes.toByteArray();
    }
    private final Instrumentation.ActivityMonitor mock=new Instrumentation.ActivityMonitor(){
        public Instrumentation.ActivityResult onStartActivity(Intent it){
            try{
                if(MediaStore.ACTION_IMAGE_CAPTURE.equals(it.getAction())){
                    Uri u=it.getParcelableExtra(MediaStore.EXTRA_OUTPUT);
                    try(OutputStream out=c.getContentResolver().openOutputStream(u,"w")){out.write(original);}
                }else if(Intent.ACTION_CHOOSER.equals(it.getAction())){
                    Intent editor=it.getParcelableExtra(Intent.EXTRA_INTENT);
                    Uri u=editor.getData();
                    require(Intent.ACTION_EDIT.equals(editor.getAction()) && u.getLastPathSegment().startsWith("edit-"),"edit URI");
                    if(editorMode==0)return new Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null);
                    if(editorMode>=2){
                        try(OutputStream out=c.getContentResolver().openOutputStream(u,"wt")){
                            out.write(editorMode==2?edited:new byte[]{1,2,3});
                        }
                    }
                }else return null;
                return new Instrumentation.ActivityResult(Activity.RESULT_OK,null);
            }catch(Exception e){
                problem=e.toString();
                return new Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null);
            }
        }
    };
    private static PhotoTest instance;
    private volatile Review current;
    public static final class TestHome extends Home {
        public void startActivityForResult(Intent it,int req){
            if(req==REVIEW){
                instance.current=instance.inflate(TestReview.class,it);
            }else{
                Instrumentation.ActivityResult r=instance.mock.onStartActivity(it);
                onActivityResult(req,r.getResultCode(),r.getResultData());
            }
        }
        void prepare(boolean start){} // The isolated test store never starts a network service.
    }
    public static final class TestReview extends Review {
        public void startActivityForResult(Intent it,int req){
            Instrumentation.ActivityResult r=instance.mock.onStartActivity(it);
            onActivityResult(req,r.getResultCode(),r.getResultData());
        }
        void confirm(){instance.home.onActivityResult(Home.REVIEW,RESULT_OK,null);}
        public void finish(){instance.home.onActivityResult(Home.REVIEW,RESULT_CANCELED,null);}
    }
    private <T extends Activity> T inflate(Class<T> type,Intent intent){
        try{
            android.content.pm.ActivityInfo info=c.getPackageManager().getActivityInfo(intent.getComponent(),0);
            T a=type.cast(test.newActivity(type,c,new Binder(),(Application)c.getApplicationContext(),intent,info,"Test",null,null,null));
            a.setTheme(android.R.style.Theme_Material_Light_NoActionBar);
            test.callActivityOnCreate(a,null);
            return a;
        }catch(Exception e){
            problem=android.util.Log.getStackTraceString(e);
            return null;
        }
    }
    void run(Bundle result) throws Exception {
        instance=this;
        original=chart(4032,3024,Color.rgb(160,160,160));
        edited=chart(640,480,Color.WHITE);
        fake=new ParcelStore(new File(c.getCacheDir(),"test-"+Files.id()));
        try{
            test.runOnMainSync(()->{
                home=inflate(TestHome.class,new Intent(c,Home.class));
                if(home!=null){home.store=fake;home.last="";home.refresh();}
            });
            require(home!=null,"No home");
            checkFlow(result);
        }finally{
            instance=null;
            for(File d:new File[]{fake.in,fake.sent,fake.out}){
                File[] list=d.listFiles();
                if(list!=null)for(File f:list)f.delete();
                d.delete();
            }
            fake.in.getParentFile().delete();
        }
    }
    private void require(boolean value,String label) throws IOException {
        if(!value)throw new IOException(label+(problem==null?"":" "+problem));
    }
    private void waitFor(BooleanSupplier condition,String label) throws Exception {
        AtomicBoolean met=new AtomicBoolean();
        for(int i=0;i<180;i++){
            test.runOnMainSync(()->met.set(condition.getAsBoolean()));
            if(met.get())return;
            Thread.sleep(60);
        }
        throw new IOException("Timeout "+label+" "+problem);
    }
    private void tapCamera(boolean edit){
        test.runOnMainSync(()->{
            String name=edit?"Снять и отредактировать":"Снять и сразу отправить";
            for(int i=0;i<home.page.getChildCount();i++){
                View v=home.page.getChildAt(i);
                if(v instanceof Button && name.contentEquals(((Button)v).getText())){v.performClick();return;}
            }
            problem="No button "+name;
        });
    }
    private Review review() throws Exception {
        current=null;
        tapCamera(true);
        Review r=current;
        require(r!=null,"No preview");
        waitFor(()->!r.busy && r.image!=null,"reading preview");
        return r;
    }
    private void snapshot(Activity a,String name) throws Exception {
        Bitmap[] shot=new Bitmap[1];
        test.runOnMainSync(()->{
            View root=a.getWindow().getDecorView();
            root.measure(View.MeasureSpec.makeMeasureSpec(1096,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2400,View.MeasureSpec.EXACTLY));
            root.layout(0,0,1096,2400);
            shot[0]=Bitmap.createBitmap(480,Math.round(480f*root.getHeight()/root.getWidth()),Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(shot[0]);
            canvas.scale(480f/root.getWidth(),480f/root.getWidth());
            root.draw(canvas);
        });
        try(OutputStream out=new FileOutputStream(new File(c.getExternalCacheDir(),name+".png"))){
            shot[0].compress(Bitmap.CompressFormat.PNG,100,out);
        }
        shot[0].recycle();
    }
    private void checkFlow(Bundle result) throws Exception {
        snapshot(home,"home-test");
        Review cancel=review();
        require(ParcelStore.list(fake.out).length==0,"queued before cancel");
        test.runOnMainSync(()->cancel.cancel.performClick());
        waitFor(()->home.captureId==null,"cancel");
        require(ParcelStore.list(fake.out).length==0,"cancel leaked original");
        result.putString("cancel","no file queued");
        Review r=review();
        test.runOnMainSync(()->{r.contrast.setProgress(35);r.brightness.setProgress(10);});
        snapshot(r,"preview-test");
        require(ParcelStore.list(fake.out).length==0,"queued on edit");
        for(int mode=0;mode<=3;mode++){
            editorMode=mode;
            test.runOnMainSync(()->r.other.performClick());
            waitFor(()->!r.busy && !r.external.exists(),"editor "+mode);
            require(r.base.isFile()==(mode>=2),"wrong external outcome "+mode);
            if(mode>=2)require(Arrays.equals(edited,java.nio.file.Files.readAllBytes(r.base.toPath())),"lost edit");
            require(Arrays.equals(original,java.nio.file.Files.readAllBytes(r.original.toPath())),"camera bytes changed");
            require(ParcelStore.list(fake.out).length==0,"editor sent a file");
        }
        require(r.image.getWidth()==640,"external preview");
        result.putString("editor","cancel, unchanged, edited copy, corrupt result rejected, original intact");
        test.runOnMainSync(()->r.reset.performClick());
        waitFor(()->!r.busy && !r.base.isFile(),"restore");
        test.runOnMainSync(()->{
            r.rotate.performClick();r.mono.setChecked(true);
            r.contrast.setProgress(35);r.brightness.setProgress(10);
        });
        require(ParcelStore.list(fake.out).length==0,"queued before send");
        test.runOnMainSync(()->r.send.performClick());
        waitFor(()->ParcelStore.list(fake.out).length>0,"edited send");
        File[] files=ParcelStore.list(fake.out);
        require(files.length==1,"duplicate");
        Bitmap b=Photo.read(files[0],false);
        require(b.getWidth()==3024 && b.getHeight()==4032,"rotation");
        int gray=b.getPixel(1100,1100),ink=b.getPixel(2800,160);
        require(Math.abs(Color.red(gray)-184)<5,"brightness or contrast "+Color.red(gray));
        require(Math.abs(Color.red(ink)-Color.green(ink))<4 && Color.red(ink)<120,"monochrome or rotation");
        b.recycle();
        result.putString("adjusted","3024x4032, tone and rotation correct, only one file after send");
        tapCamera(false);
        waitFor(()->ParcelStore.list(fake.out).length>=2,"instant send");
        files=ParcelStore.list(fake.out);
        require(files.length==2 && Arrays.equals(original,java.nio.file.Files.readAllBytes(files[0].toPath())),"fast path recompressed");
        result.putString("instant","original delivered to test queue byte for byte");
        Review copy=review();
        editorMode=2;
        test.runOnMainSync(()->copy.other.performClick());
        waitFor(()->!copy.busy && copy.usingCopy,"return edited");
        require(ParcelStore.list(fake.out).length==2,"premature send");
        test.runOnMainSync(()->copy.send.performClick());
        waitFor(()->ParcelStore.list(fake.out).length>=3,"send copy");
        files=ParcelStore.list(fake.out);
        require(files.length==3 && Arrays.equals(edited,java.nio.file.Files.readAllBytes(files[0].toPath())),"wrong copy sent");
        result.putString("editedFile","only edited version queued on confirmation");
        require(problem==null,"unexpected intent error");
    }
}
