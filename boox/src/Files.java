package ru.lectures.bridge;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.*;

public final class Files extends ContentProvider {
    static final String AUTH="ru.lectures.bridge.files";
    static Uri uri(File f) {
        return new Uri.Builder().scheme("content").authority(AUTH)
            .appendPath(f.getParentFile().getName()).appendPath(f.getName()).build();
    }
    static final int GRANTS=Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    static String id(){return UUID.randomUUID().toString().replace("-","");}
    static File temp(Context c,String prefix,String id) {
        if(id==null || !id.matches("[0-9a-f]{32}"))throw new IllegalArgumentException();
        return new File(c.getCacheDir(),prefix+"-"+id+".jpg");
    }
    static void discard(Context c,String id){
        for(String p:new String[]{"camera","base","ready","edit","import"})temp(c,p,id).delete();
    }
    private File resolve(Uri u) {
        List<String> s=u.getPathSegments();
        if (s.size()!=2 || !AUTH.equals(u.getAuthority())) throw new SecurityException();
        String id=s.get(1);
        if(s.get(0).equals("cache") && id.matches("(camera|edit)-[0-9a-f]{32}\\.jpg"))
            return new File(getContext().getCacheDir(),id);
        if (!s.get(0).equals("in") || !id.matches("[0-9a-f]{32}-[^/\\\\]+")) throw new SecurityException();
        return new File(new File(getContext().getFilesDir(),"in"),id);
    }
    public boolean onCreate(){return true;}
    public String getType(Uri u) {
        try {return ParcelStore.mime(resolve(u).getName());}
        catch(IOException e){return null;}
    }
    public Cursor query(Uri u,String[] columns,String sel,String[] args,String sort) {
        File f=resolve(u);
        if(columns==null) columns=new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        MatrixCursor c=new MatrixCursor(columns);
        MatrixCursor.RowBuilder row=c.newRow();
        for(String col:columns){
            if (OpenableColumns.DISPLAY_NAME.equals(col)) row.add(f.getParentFile().equals(getContext().getCacheDir())?f.getName():ParcelStore.title(f));
            else if (OpenableColumns.SIZE.equals(col)) row.add(f.length());
            else row.add(null);
        }
        return c;
    }
    public ParcelFileDescriptor openFile(Uri u,String mode) throws FileNotFoundException {
        File f=resolve(u);
        if (!"r".equals(mode) && !f.getParentFile().equals(getContext().getCacheDir()))throw new SecurityException();
        return ParcelFileDescriptor.open(f,ParcelFileDescriptor.parseMode(mode));
    }
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    public int update(Uri u,ContentValues v,String sel,String[] a){throw new UnsupportedOperationException();}
    public int delete(Uri u,String sel,String[] a){throw new UnsupportedOperationException();}
}
