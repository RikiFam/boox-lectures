package ru.lectures.bridge;

import java.io.*;
import java.util.*;
import java.security.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

final class ParcelStore {
    static final long LIMIT = 128L << 20;
    private static final int MAGIC = 0x4c454303;
    private static final int BATCH = 8;
    final File in, out, sent;

    ParcelStore(File root) {
        in = new File(root, "in");
        out = new File(root, "out");
        sent = new File(root, "sent");
        in.mkdirs(); out.mkdirs(); sent.mkdirs();
    }
    static String title(File f) { return f.getName().substring(33); }
    static String mime(String name) throws IOException {
        String ext = name.toLowerCase(Locale.ROOT);
        if (ext.endsWith(".png")) return "image/png";
        if (ext.endsWith(".jpg") || ext.endsWith(".jpeg")) return "image/jpeg";
        if (ext.endsWith(".pdf")) return "application/pdf";
        if (ext.endsWith(".note")) return "application/note";
        throw new IOException("Поддерживаются JPEG, PNG, PDF и .note");
    }
    static String clean(String name) throws IOException {
        if (name == null) throw new IOException("Нет имени файла");
        String base = name.replaceAll("[^\\p{L}\\p{M}\\p{N} ()_.-]", "_").trim();
        if (base.length() > 62) base = base.substring(base.length()-62);
        if (base.startsWith(".") || base.isEmpty()) throw new IOException("Неверное имя");
        mime(base);
        return base;
    }
    static File[] list(File dir) {
        File[] items = dir.listFiles(f -> f.isFile() && f.getName().matches("[a-f0-9]{32}-.+"));
        if (items == null) return new File[0];
        Arrays.sort(items, Comparator.comparingLong(File::lastModified).reversed());
        return items;
    }
    private static void validate(File file, String name) throws IOException {
        try (InputStream input = new BufferedInputStream(new FileInputStream(file))) {
            int a=input.read(), b=input.read(), c=input.read(), d=input.read();
            switch (mime(name)) {
                case "image/png": if (a==137 && b==80 && c==78 && d==71) return; break;
                case "image/jpeg": if (a==255 && b==216 && c==255) return; break;
                case "application/pdf": if (a=='%' && b=='P' && c=='D' && d=='F') return; break;
                case "application/note": if (a=='P' && b=='K' && c==3 && d==4) return; break;
            }
        }
        throw new IOException("Проверь формат файла");
    }
    private static void move(File from, File to) throws IOException {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE);
    }
    // A repeat request from the library can use a new transfer ID for the same document.
    // Keep distinct versions and never suppress a deliberate new camera shot.
    private boolean alreadyReceived(File dest,long size,byte[] digest) throws IOException {
        String suffix="-"+title(dest);
        File[] earlier=in.listFiles(f -> f.isFile() && f.getName().endsWith(suffix)
            && f.getName().length()==dest.getName().length() && f.length()==size);
        if(earlier!=null)for(File f:earlier){
            try(InputStream old=new FileInputStream(f)){
                if(MessageDigest.isEqual(digest,copy(old,null,size)))return true;
            }
        }
        return false;
    }
    File queue(String name, InputStream src) throws IOException {
        return queue(name,src,"");
    }
    private File ticket(File f){return new File(out,"."+f.getName().substring(0,32)+".session");}
    File queue(String name, InputStream src,String session) throws IOException {
        name=clean(name);
        File tmp=File.createTempFile("new", ".part", out);
        File f=new File(out, UUID.randomUUID().toString().replace("-","")+"-"+name);
        try {
            try (OutputStream sink = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536];
                long total=0;
                for (int n; (n=src.read(buf))!=-1;) {
                    total+=n;
                    if (total>LIMIT) throw new IOException("Файл больше 128 МБ");
                    sink.write(buf,0,n);
                }
            }
            validate(tmp,name);
            if(session.matches("[a-f0-9-]{36}"))Files.write(ticket(f).toPath(),session.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            move(tmp,f);
            return f;
        } finally { tmp.delete(); }
    }
    private static byte[] copy(InputStream src, OutputStream dst, long size) throws IOException {
        MessageDigest digest;
        try { digest=MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IOException(e); }
        byte[] buf = new byte[65536];
        while (size>0) {
            int n=src.read(buf,0,(int)Math.min(size,buf.length));
            if (n<0) throw new EOFException();
            digest.update(buf,0,n);
            if (dst!=null) dst.write(buf,0,n);
            size-=n;
        }
        return digest.digest();
    }
    void send(DataInputStream from, DataOutputStream to) throws IOException {
        File[] items=list(out);
        int n=Math.min(items.length,BATCH);
        to.writeInt(MAGIC); to.writeInt(n); to.flush();
        for (int i=items.length-1;i>=items.length-n;i--) {
            File f=items[i];
            to.writeUTF(f.getName());
            File token=ticket(f);
            to.writeUTF(token.isFile()?new String(Files.readAllBytes(token.toPath()),java.nio.charset.StandardCharsets.US_ASCII):"");
            to.writeLong(f.length());
            try (FileInputStream file = new FileInputStream(f)) {
                to.write(copy(file,to,f.length()));
            }
            to.flush();
            if (from.readInt()!=MAGIC) throw new IOException("Нет подтверждения приёма");
            move(f,new File(sent,f.getName()));
            token.delete();
        }
    }
    interface Accepted { void onFile(File f,String token); }
    void receive(DataInputStream from, DataOutputStream to, Accepted callback) throws IOException {
        if (from.readInt()!=MAGIC) throw new IOException("Неверная версия обмена");
        int count=from.readInt();
        if (count<0 || count>BATCH) throw new IOException("Неверный размер пакета");
        for (int i=0;i<count;i++) {
            String id=from.readUTF();
            String token=from.readUTF();
            long size=from.readLong();
            if (!id.matches("[0-9a-f]{32}-.+") || !clean(id.substring(33)).equals(id.substring(33))
                || size<4 || size>LIMIT) throw new IOException("Неверное вложение");
            File dest=new File(in,id);
            File tmp=File.createTempFile("recv", ".part", in);
            try {
                byte[] got;
                try (FileOutputStream stream=new FileOutputStream(tmp)) {
                    got=copy(from,stream,size);
                    stream.getFD().sync();
                }
                byte[] expected=new byte[32]; from.readFully(expected);
                if (!MessageDigest.isEqual(got,expected)) throw new IOException("Файл повреждён");
                if (!dest.exists()) {
                    validate(tmp,title(dest));
                    if(!token.isEmpty() || !alreadyReceived(dest,size,got)){
                        move(tmp,dest);
                        callback.onFile(dest,token);
                    }
                } else {
                    try (InputStream old=new FileInputStream(dest)) {
                        if (dest.length()!=size || !MessageDigest.isEqual(got,copy(old,null,size)))
                            throw new IOException("Конфликт версий");
                    }
                }
                to.writeInt(MAGIC); to.flush();
            } finally { tmp.delete(); }
        }
    }
}
