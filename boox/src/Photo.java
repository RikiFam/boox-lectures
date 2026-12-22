package ru.lectures.bridge;

import android.graphics.*;
import java.io.*;
import java.security.*;

/** One snapshot of the controls. Both the preview and the outgoing image use draw(). */
final class Photo {
    final int contrast, brightness, turns;
    final boolean mono;
    Photo(int contrast,int brightness,int turns,boolean mono){
        this.contrast=contrast;
        this.brightness=brightness;
        this.turns=turns;
        this.mono=mono;
    }
    static Bitmap read(File f,boolean preview) throws IOException {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(f),(d,info,source)->{
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
            int w=info.getSize().getWidth(), h=info.getSize().getHeight();
            double limit=preview?1800:8192;
            double scale=Math.min(limit/Math.max(w,h),Math.sqrt((preview?3000000:13000000)/((double)w*h)));
            if(scale<1)d.setTargetSize(Math.max(1,(int)Math.round(w*scale)),Math.max(1,(int)Math.round(h*scale)));
        });
    }
    void draw(Canvas canvas,Bitmap src,int width,int height){
        boolean swap=turns%2!=0;
        int w=src.getWidth(),h=src.getHeight();
        float scale=Math.min(width/(float)(swap?h:w),height/(float)(swap?w:h));
        Matrix position=new Matrix();
        position.setTranslate(-w/2f,-h/2f);
        position.postRotate(90*turns);
        position.postScale(scale,scale);
        position.postTranslate(width/2f,height/2f);
        float k=1+contrast/100f, bias=(1-k)*127.5f+brightness*1.275f;
        ColorMatrix color=new ColorMatrix(new float[]{
            k,0,0,0,bias, 0,k,0,0,bias, 0,0,k,0,bias, 0,0,0,1,0
        });
        if(mono){
            ColorMatrix gray=new ColorMatrix();
            gray.setSaturation(0);
            color.preConcat(gray);
        }
        Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
        paint.setColorFilter(new ColorMatrixColorFilter(color));
        RectF frame=new RectF(0,0,w,h);
        position.mapRect(frame);
        Paint paper=new Paint();
        paper.setColor(Color.WHITE);
        canvas.drawRect(frame,paper);
        canvas.drawBitmap(src,position,paint);
    }
    void write(File source,File target) throws IOException {
        if(turns==0 && contrast==0 && brightness==0 && !mono){
            BitmapFactory.Options info=new BitmapFactory.Options();
            info.inJustDecodeBounds=true;
            BitmapFactory.decodeFile(source.getPath(),info);
            if("image/jpeg".equals(info.outMimeType) && info.outWidth>0 && info.outHeight>0
                    && Math.max(info.outWidth,info.outHeight)<=8192 && (long)info.outWidth*info.outHeight<=13000000){
                try(InputStream in=new FileInputStream(source)){copy(in,target);}
                return;
            }
        }
        Bitmap b=read(source,false),out=null;
        try(FileOutputStream dst=new FileOutputStream(target)){
            int w=b.getWidth(),h=b.getHeight();
            out=Bitmap.createBitmap(turns%2==0?w:h,turns%2==0?h:w,Bitmap.Config.ARGB_8888);
            draw(new Canvas(out),b,out.getWidth(),out.getHeight());
            if(!out.compress(Bitmap.CompressFormat.JPEG,95,dst))throw new IOException("JPEG");
        }finally{
            b.recycle();
            if(out!=null)out.recycle();
        }
    }
    /** Compare the actual bytes, since some editors return OK even after saving elsewhere. */
    static byte[] copy(InputStream src,File dst) throws IOException {
        MessageDigest hash;
        try{hash=MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException e){throw new IOException(e);}
        if(src==null)throw new FileNotFoundException();
        try(OutputStream out=dst==null?null:new FileOutputStream(dst)){
            byte[] buf=new byte[65536];
            long size=0;
            for(int n;(n=src.read(buf))!=-1;){
                size+=n;
                if(size>ParcelStore.LIMIT)throw new IOException("128 MB");
                hash.update(buf,0,n);
                if(out!=null)out.write(buf,0,n);
            }
            if(size==0)throw new EOFException();
        }
        return hash.digest();
    }
}
