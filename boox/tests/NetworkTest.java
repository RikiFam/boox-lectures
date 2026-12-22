package ru.lectures.bridge;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.*;
import android.os.Bundle;
import java.io.File;
import java.security.MessageDigest;
import java.nio.file.Files;

// Included only in the ADB test build. Does not use the camera or any existing photo.
public final class NetworkTest extends Instrumentation {
    private Bundle args;
    public void onCreate(Bundle b) {super.onCreate(b);args=b;start();}
    public void onStart(){
        Bundle result=new Bundle();
        try {
            Context c=getTargetContext();
            if("photo".equals(args.getString("test"))){
                new PhotoTest(this).run(result);
                finish(0,result);
                return;
            }
            if (Identity.open(c)==null)throw new IllegalStateException("Pair first");
            ParcelStore store=new ParcelStore(c.getFilesDir());
            c.startForegroundService(new Intent(c,Exchange.class));
            long end=System.currentTimeMillis()+1000L*Integer.parseInt(args.getString("seconds","75"));
            if ("jpeg".equals(args.getString("send"))) {
                for(int i=0;i<80 && Notebook.remote.isEmpty();i++)Thread.sleep(250);
                if(Notebook.remote.isEmpty())throw new IllegalStateException("Connect BOOX with insertion enabled first");
                {
                    Bitmap b=Bitmap.createBitmap(4032,3024,Bitmap.Config.ARGB_8888);
                    Canvas canvas=new Canvas(b);canvas.drawColor(Color.WHITE);
                    Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
                    pen.setTextSize(205);pen.setColor(Color.BLACK);
                    canvas.drawText("Лекции    /    JPEG   4032 × 3024",290,540,pen);
                    pen.setStrokeWidth(40);pen.setStyle(Paint.Style.STROKE);
                    pen.setColor(Color.rgb(12,99,75));canvas.drawRect(210,730,3822,2720,pen);
                    pen.setColor(Color.rgb(190,42,18));canvas.drawCircle(2016,1725,712,pen);
                    java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
                    b.compress(Bitmap.CompressFormat.JPEG,96,bytes);b.recycle();
                    store.queue("Проверка 12 Мп.jpg",new java.io.ByteArrayInputStream(bytes.toByteArray()),Notebook.remote);
                }
            }
            String previous="";
            while(System.currentTimeMillis()<end){
                Thread.sleep(1000);
                String state=Exchange.status+" received="+ParcelStore.list(store.in).length
                    +" sent="+ParcelStore.list(store.sent).length+" pending="+ParcelStore.list(store.out).length;
                if(!state.equals(previous)){
                    previous=state; Bundle update=new Bundle();update.putString("state",state);sendStatus(1,update);
                }
                for(File f:ParcelStore.list(store.in)){
                    if(ParcelStore.title(f).equals(args.getString("originalName","Trial.note")) && f.length()<2000000){
                        byte[] digest=MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(f.toPath()));
                        StringBuilder hex=new StringBuilder();for(byte b:digest)hex.append(String.format("%02x",b));
                        result.putString("original",hex.toString());
                    }
                }
            }
            result.putString("state",previous);
            finish(0,result);
        }catch(Exception e){result.putString("error",android.util.Log.getStackTraceString(e));finish(-1,result);}
    }
}
