package ru.lectures.bridge;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.*;
import android.os.IBinder;
import java.io.*;
import java.net.*;
import java.util.*;
import javax.net.ssl.*;

public final class Exchange extends Service {
    // Keep an enabled phone connection across APK updates without opening over another app.
    public static final class AfterUpdate extends android.content.BroadcastReceiver {
        public void onReceive(android.content.Context c,Intent it){
            if(Intent.ACTION_MY_PACKAGE_REPLACED.equals(it.getAction()) && !Identity.reader()
                    && c.getSharedPreferences("session",0).getBoolean("resume",false)){
                try{c.startForegroundService(new Intent(c,Exchange.class));}
                catch(IllegalStateException e){android.util.Log.w("Lectures","Open the app to resume");}
            }
        }
    }
    private static final int PORT=43863, ONGOING=21;
    private static final String CHANNEL="link", ARRIVED="receipt";
    static volatile String status="Обмен остановлен";
    static volatile boolean running, linked;
    private volatile boolean stop;
    private volatile Socket current;
    private volatile SSLServerSocket server;
    private volatile DatagramSocket discovery;
    private NotificationManager alerts;
    private ParcelStore files;
    private final Library library = new Library();

    public IBinder onBind(Intent intent) { return null; }

    private Notification notice(String channel,String title,String text,File file) {
        Intent open=new Intent(this,Home.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (file!=null) open.setAction(file.getName());
        PendingIntent tap=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b=new Notification.Builder(this,channel).setSmallIcon(R.drawable.notebook)
            .setContentTitle(title).setContentText(text).setContentIntent(tap)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true);
        if (file!=null) return b.setAutoCancel(true).build();
        Intent quit=new Intent(this,Exchange.class).setAction("stop");
        return b.setOngoing(true).addAction(new Notification.Action.Builder(null,"Остановить",
            PendingIntent.getService(this,1,quit,PendingIntent.FLAG_IMMUTABLE)).build()).build();
    }
    private void update(String s,boolean online) {
        if (stop) return;
        linked=online;
        if (!status.equals(s)) {
            status=s;
            alerts.notify(ONGOING,notice(CHANNEL,"Лекции",s,null));
        }
    }
    public void onCreate() {
        super.onCreate();
        alerts=getSystemService(NotificationManager.class);
        alerts.createNotificationChannel(new NotificationChannel(CHANNEL,"Соединение",NotificationManager.IMPORTANCE_LOW));
        alerts.createNotificationChannel(new NotificationChannel(ARRIVED,"Новые файлы",NotificationManager.IMPORTANCE_HIGH));
        files=new ParcelStore(getFilesDir());
    }
    public int onStartCommand(Intent intent,int flags,int id) {
        if (intent!=null && "stop".equals(intent.getAction())) {
            getSharedPreferences("session",0).edit().putBoolean("resume",false).apply();
            stopSelf();return START_NOT_STICKY;
        }
        if (!running) {
            running=true;
            status="Подключение…";
            startForeground(ONGOING,notice(CHANNEL,"Лекции",status,null),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            new Thread(this::run,"lectures-link").start();
        }
        return START_NOT_STICKY;
    }
    private void received(File f,String session) {
        if (stop) return;
        if (Identity.reader() && !session.isEmpty() && Notebook.incoming(f,session)) return;
        String t=Identity.reader() && Home.image(f) ? "Снимок во входящих · Вставить вручную" : "Файл получен · Открыть";
        alerts.notify(f.getName(),22,notice(ARRIVED,t,ParcelStore.title(f),f));
    }
    private void sync(SSLSocket s,boolean client) throws Exception {
        current=s;
        try (SSLSocket socket=s) {
            socket.setSoTimeout(9000);
            socket.setTcpNoDelay(true);
            socket.startHandshake();
            socket.setSoTimeout(45000);
            DataInputStream from=new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            DataOutputStream to=new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            if(client)Notebook.newConnection();
            update(client?"Xperia на связи":"BOOX на связи",true);
            while (!stop) {
                if(client) {
                    to.writeUTF(Notebook.token());
                    files.send(from,to);
                    library.serve(this,files,from,to);
                    files.receive(from,to,this::received);
                } else {
                    Notebook.remote=from.readUTF();
                    files.receive(from,to,this::received);
                    Library.ask(from,to);
                    files.send(from,to);
                }
                if(client) Thread.sleep(800);
            }
        } finally {current=null; Notebook.remote="";if(client)Notebook.disconnected();}
    }
    private void run() {
        try {
            SSLContext ctx=Identity.open(this);
            if (ctx==null) {update("Нужно сопряжение по USB",false);return;}
            if (Identity.reader()) connect(ctx); else listen(ctx);
        } catch (Exception ex) {
            android.util.Log.w("Lectures","Link: "+ex.getClass().getSimpleName()+" "+ex.getMessage());
            update("Не удалось начать обмен",false);
        } finally { if (!stop) stopSelf(); }
    }
    private void listen(SSLContext ctx) throws Exception {
        try (SSLServerSocket listener=(SSLServerSocket)ctx.getServerSocketFactory().createServerSocket(PORT)) {
            server=listener;
            listener.setNeedClientAuth(true);
            listener.setSoTimeout(3000);
            new Thread(this::reply,"lectures-discovery").start();
            while (!stop) {
                update("Ожидание BOOX",false);
                try { sync((SSLSocket)listener.accept(),false); }
                catch (SocketTimeoutException ignored) {}
                catch (Exception e) { log(e); }
            }
        }
    }
    private void reply() {
        try (DatagramSocket udp=new DatagramSocket(PORT,InetAddress.getByName("0.0.0.0"))) {
            discovery=udp;
            udp.setSoTimeout(3000);
            while(!stop) {
                DatagramPacket p=new DatagramPacket(new byte[32],32);
                try {udp.receive(p);} catch (SocketTimeoutException idle) {continue;}
                byte[] b=p.getData();
                if (p.getLength()!=12 || !p.getAddress().isSiteLocalAddress()
                    || b[0]!='L' || b[1]!='E' || b[2]!='C' || b[3]!='?') continue;
                b[3]='!';
                udp.send(p);
            }
        } catch (Exception e) {log(e);}
    }
    private void connect(SSLContext ctx) throws Exception {
        ConnectivityManager cm=getSystemService(ConnectivityManager.class);
        InetAddress last=null;
        while (!stop) {
            update("Ожидание Xperia по Wi-Fi",false);
            Network wifi=null;
            for (Network n:cm.getAllNetworks()) {
                NetworkCapabilities c=cm.getNetworkCapabilities(n);
                if (c!=null && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) {wifi=n;break;}
            }
            if (wifi!=null) {
                try {
                    InetAddress candidate=last==null?discover(wifi,cm.getLinkProperties(wifi)):last;
                    last=null;
                    if (candidate!=null && !stop) {
                        try (Socket raw=wifi.getSocketFactory().createSocket()) {
                            raw.connect(new InetSocketAddress(candidate,PORT),2500);
                            SSLSocket tls=(SSLSocket)ctx.getSocketFactory().createSocket(raw,candidate.getHostAddress(),PORT,true);
                            last=candidate;
                            sync(tls,true);
                        }
                    }
                } catch (Exception e) {
                    if (!linked) last=null;
                    log(e);
                }
            }
            update("Ожидание Xperia по Wi-Fi",false);
            Thread.sleep(1800);
        }
    }
    private InetAddress discover(Network network,LinkProperties props) throws Exception {
        if (props==null || props.getInterfaceName()==null) return null;
        NetworkInterface nic=NetworkInterface.getByName(props.getInterfaceName());
        Set<InetAddress> dst=new LinkedHashSet<>();
        for (RouteInfo route:props.getRoutes()) {
            InetAddress gw=route.getGateway();
            if (gw instanceof Inet4Address && gw.isSiteLocalAddress()) dst.add(gw);
        }
        if (nic!=null) for (InterfaceAddress a:nic.getInterfaceAddresses())
            if (a.getBroadcast()!=null) dst.add(a.getBroadcast());
        byte[] nonce=new byte[12];
        new java.security.SecureRandom().nextBytes(nonce);
        nonce[0]='L'; nonce[1]='E'; nonce[2]='C'; nonce[3]='?';
        try (DatagramSocket udp=new DatagramSocket()) {
            discovery=udp;
            network.bindSocket(udp);
            udp.setBroadcast(true);
            for (InetAddress a:dst) {
                try { udp.send(new DatagramPacket(nonce,nonce.length,a,PORT)); } catch (IOException ignored) {}
            }
            nonce[3]='!';
            udp.setSoTimeout(1200);
            DatagramPacket p=new DatagramPacket(new byte[13],13);
            try { udp.receive(p); } catch (SocketTimeoutException idle) { return null; }
            if (p.getLength()==12 && p.getPort()==PORT && p.getAddress().isSiteLocalAddress()
                && Arrays.equals(nonce,Arrays.copyOf(p.getData(),12))) return p.getAddress();
            return null;
        }
    }
    private void log(Exception e) {
        if(!stop) android.util.Log.i("Lectures",e.getClass().getSimpleName()+": "+e.getMessage());
    }
    public void onDestroy() {
        stop=true;
        Notebook.disconnected();
        Notebook.remote="";
        running=false;
        linked=false;
        status="Обмен остановлен";
        for (Closeable s:new Closeable[]{server,current,discovery}) if (s!=null) try {s.close();}catch(IOException ignored){}
        super.onDestroy();
    }
}
