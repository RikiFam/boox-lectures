package ru.lectures.bridge;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.MediaStore;
import java.io.*;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;

// All file identifiers are issued by the BOOX. The phone never supplies an Android path.
final class Library {
    private static final String KEY="folder";
    static final int MAX=8192;
    static final class Item {
        final String key, path;
        final long size;
        final Uri uri;
        Item(String key,String path,long size,Uri uri) {
            this.key=key; this.path=path; this.size=size; this.uri=uri;
        }
    }
    private final Map<String,Item> allowed=new LinkedHashMap<>();
    private String indexed="";
    static volatile List<Item> catalog=Collections.emptyList();
    static volatile String report="";
    static volatile boolean busy;
    static volatile int revision;
    private static final ConcurrentLinkedQueue<List<String>> commands=new ConcurrentLinkedQueue<>();

    static String folder(Context ctx) {return ctx.getSharedPreferences("session",0).getString(KEY,"");}
    static void choose(Context ctx,Uri u) {
        ContentResolver content=ctx.getContentResolver();
        String previous=folder(ctx);
        if(u!=null)content.takePersistableUriPermission(u,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        String selected=u==null?"":u.toString();
        ctx.getSharedPreferences("session",0).edit().putString(KEY,selected).apply();
        if(!previous.isEmpty()&&!previous.equals(selected)){
            try{content.releasePersistableUriPermission(Uri.parse(previous),Intent.FLAG_GRANT_READ_URI_PERMISSION);}
            catch(SecurityException ignored){}
        }
    }
    static void request(List<String> ids) {
        if(busy)return;
        busy=true;
        report=ids.isEmpty()?"Читаю список на BOOX…":"Запрошено файлов   "+ids.size();
        commands.add(new ArrayList<>(ids));
    }
    private static String safe(String s) {
        if(s==null)return "Без названия";
        s=s.replaceAll("[\\p{Cntrl}/\\\\]","_");
        return s.substring(0,Math.min(180,s.length()));
    }
    private void scan(ContentResolver resolver,Uri tree,String dir,String prefix,Set<String> seen,int depth) throws IOException {
        if(!seen.add(dir))return;
        if(depth>32 || seen.size()>MAX)throw new IOException("Слишком много папок. Выбери одну из вложенных.");
        Uri u=DocumentsContract.buildChildDocumentsUriUsingTree(tree,dir);
        String[] cols={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE};
        List<String[]> folders=new ArrayList<>();
        try(Cursor c=resolver.query(u,cols,null,null,null)){
            if(c==null)throw new IOException("Папка недоступна");
            while(c.moveToNext()){
                String id=c.getString(0),name=safe(c.getString(1)),type=c.getString(2);
                if (name.startsWith("."))continue;
                if(Document.MIME_TYPE_DIR.equals(type)){
                    folders.add(new String[]{id,name});
                    continue;
                }
                String lower=name.toLowerCase(Locale.ROOT);
                if(!lower.endsWith(".note")&&!lower.endsWith(".pdf")&&!lower.endsWith(".png")
                   &&!lower.endsWith(".jpg")&&!lower.endsWith(".jpeg"))continue;
                String key=UUID.randomUUID().toString();
                if(allowed.size()>=MAX)throw new IOException("Выбери папку поменьше");
                allowed.put(key,new Item(key,prefix+name,c.getLong(3),DocumentsContract.buildDocumentUriUsingTree(tree,id)));
            }
        }
        for(String[] sub:folders)scan(resolver,tree,sub[0],prefix+sub[1]+" / ",seen,depth+1);
    }
    void serve(Context ctx,ParcelStore store,DataInputStream from,DataOutputStream to) throws IOException {
        int count=from.readInt();
        if(count==-1)return;
        if(count<0||count>MAX)throw new IOException("Некорректный запрос");
        String current=folder(ctx);
        if(count==0){
            allowed.clear();
            indexed=current;
            String message="";
            if(current.isEmpty())message="На книге нажми «Выбрать папку выгрузки» и укажи папку note.";
            else try {
                Uri tree=Uri.parse(current);
                scan(ctx.getContentResolver(),tree,DocumentsContract.getTreeDocumentId(tree),"",new HashSet<>(),0);
            } catch (Exception e) {
                allowed.clear();
                message=e instanceof IOException?e.getMessage():"Заново выбери папку на книге";
            }
            to.writeUTF(message==null?"Сбой чтения":message);
            to.writeInt(allowed.size());
            for(Item f:allowed.values()) {to.writeUTF(f.key);to.writeUTF(f.path);to.writeLong(f.size);}
        } else {
            List<String> keys=new ArrayList<>();
            for(int i=0;i<count;i++) keys.add(from.readUTF());
            int ok=0;
            for(String key:keys){
                Item item=allowed.get(key);
                if(item!=null && !current.isEmpty() && indexed.equals(folder(ctx)) && item.size<=ParcelStore.LIMIT){
                    try(InputStream src=ctx.getContentResolver().openInputStream(item.uri)){
                        if(src!=null) {
                            String name=item.path.substring(item.path.lastIndexOf('/')+1).trim();
                            store.queue(name,src);
                            ok++;
                        }
                    } catch(Exception ignored) {}
                }
                to.writeInt(ok);
                to.flush();
            }
        }
        to.flush();
    }
    static void ask(DataInputStream from,DataOutputStream to) throws IOException {
        List<String> q=commands.poll();
        if(q==null) {to.writeInt(-1);to.flush();return;}
        try{
            to.writeInt(q.size());
            for(String s:q)to.writeUTF(s);
            to.flush();
            if(q.isEmpty()){
                String error=from.readUTF();
                int n=from.readInt();
                if(n<0||n>MAX)throw new IOException();
                ArrayList<Item> items=new ArrayList<>();
                for(int i=0;i<n;i++)items.add(new Item(from.readUTF(),from.readUTF(),from.readLong(),null));
                items.sort(Comparator.comparing(f->f.path,String.CASE_INSENSITIVE_ORDER));
                catalog=items;
                report=!error.isEmpty()?error:n==0?"Папка пуста. Сначала экспортируй заметки в PDF или .note.":"В папке на BOOX   "+n;
                revision++;
            } else {
                int ok=0;
                for(int i=0;i<q.size();i++)ok=from.readInt();
                report="Запрошено на BOOX   "+ok+" из "+q.size()+". Одинаковые копии пропускаются.";
                if(ok<q.size())report+=". Обнови список и проверь размер файлов (до 128 МБ).";
            }
        } catch(IOException e){
            report="Связь прервалась. Обнови список и проверь полученные файлы.";
            throw e;
        } finally {busy=false;}
    }
    static void download(Context ctx,File file) throws IOException {
        ContentResolver r=ctx.getContentResolver();
        ContentValues info=new ContentValues();
        info.put(MediaStore.MediaColumns.DISPLAY_NAME,ParcelStore.title(file));
        info.put(MediaStore.MediaColumns.MIME_TYPE,ParcelStore.mime(file.getName()));
        info.put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/Лекции/");
        info.put(MediaStore.MediaColumns.IS_PENDING,1);
        Uri copy=r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,info);
        if(copy==null)throw new IOException("Не удалось создать копию");
        boolean done=false;
        try{
            try(InputStream src=new FileInputStream(file);OutputStream dst=r.openOutputStream(copy)){
                if(dst==null)throw new IOException("Не удалось сохранить файл");
                byte[] b=new byte[65536];for(int n;(n=src.read(b))!=-1;)dst.write(b,0,n);
            }
            info.clear();
            info.put(MediaStore.MediaColumns.IS_PENDING,0);
            if(r.update(copy,info,null,null)!=1)throw new IOException("Не удалось сохранить файл");
            done=true;
        }finally{if(!done)r.delete(copy,null,null);}
    }
}
