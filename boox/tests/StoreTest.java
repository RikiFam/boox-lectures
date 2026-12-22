package ru.lectures.bridge;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;

public final class StoreTest {
    private static void check(boolean ok) {
        if(!ok)throw new AssertionError();
    }
    private static void badName(String name) throws Exception {
        try { ParcelStore.clean(name);throw new AssertionError(); }
        catch(IOException expected) {}
    }
    public static void main(String[] args) throws Exception {
        File root=Files.createTempDirectory("lecture-test").toFile();
        ParcelStore phone=new ParcelStore(new File(root,"phone"));
        ParcelStore reader=new ParcelStore(new File(root,"reader"));
        byte[] slide={(byte)137,80,78,71,13,10,26,10,1,2,3};
        badName("bad.txt"); badName(".note");
        badName("../../A.png");
        try { phone.queue("bad.jpg",new ByteArrayInputStream(slide));throw new AssertionError(); }
        catch(IOException expected) {}
        String ticket=java.util.UUID.randomUUID().toString();
        File original=phone.queue("Слайд.png",new ByteArrayInputStream(slide),ticket);
        ByteArrayOutputStream copy=new ByteArrayOutputStream();
        try { phone.send(new DataInputStream(InputStream.nullInputStream()),new DataOutputStream(copy)); throw new AssertionError(); }
        catch(EOFException expected) {}
        check(original.exists());
        byte[] wire=copy.toByteArray();
        byte[] corrupt=wire.clone();corrupt[corrupt.length-1]^=1;
        int[] displayed={0};
        ParcelStore.Accepted notify=(f,t)->{check(t.equals(ticket));displayed[0]++;};
        ByteArrayOutputStream ack=new ByteArrayOutputStream();
        try { reader.receive(new DataInputStream(new ByteArrayInputStream(corrupt)),new DataOutputStream(ack),notify);throw new AssertionError(); }
        catch(IOException expected) {}
        check(ack.size()==0 && ParcelStore.list(reader.in).length==0);
        for(int i=0;i<2;i++)reader.receive(new DataInputStream(new ByteArrayInputStream(wire)),new DataOutputStream(ack),notify);
        check(displayed[0]==1);
        check(Arrays.equals(slide,Files.readAllBytes(ParcelStore.list(reader.in)[0].toPath())));
        phone.send(new DataInputStream(new ByteArrayInputStream(ack.toByteArray())), new DataOutputStream(OutputStream.nullOutputStream()));
        check(!original.exists() && ParcelStore.list(phone.sent).length==1);
        int[] versions={0};
        for(int i=0;i<3;i++){
            byte[] updated=slide.clone();
            if(i==2)updated[9]++;
            phone.queue("Слайд.png",new ByteArrayInputStream(updated));
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            phone.send(new DataInputStream(new ByteArrayInputStream(ack.toByteArray())),new DataOutputStream(data));
            reader.receive(new DataInputStream(new ByteArrayInputStream(data.toByteArray())),new DataOutputStream(ack),
                (f,t)->{check(t.isEmpty());versions[0]++;});
        }
        check(versions[0]==1 && ParcelStore.list(reader.in).length==2);
        System.out.println("OK: names, types, retry after missing ACK, corrupt body, session, deduplication, distinct revisions, delivery");
    }
}
