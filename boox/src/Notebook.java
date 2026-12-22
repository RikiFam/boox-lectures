package ru.lectures.bridge;

import android.accessibilityservice.*;
import android.app.KeyguardManager;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.ViewConfiguration;
import android.view.accessibility.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Insert only through the currently visible editor. No document IDs, recents or re-opening. */
public final class Notebook extends AccessibilityService {
    private static volatile Notebook service;
    private static volatile String connection="";
    static volatile String remote="",feedback="";
    private final Handler ui=new Handler(Looper.getMainLooper());
    private volatile boolean allowed;
    private Attempt pending;

    static boolean available(){return service!=null;}
    static boolean enabled(){Notebook n=service;return n!=null && n.allowed;}
    static void enable(boolean on){
        Notebook n=service;
        if(n==null)return;
        n.allowed=on;
        n.getSharedPreferences("session",0).edit().putBoolean("automatic",on).apply();
        feedback="";
        if(!connection.isEmpty())newConnection();
        if(!on)n.onInterrupt();
    }
    // A ticket expires on disconnect. A file delayed until a later connection is inbox-only.
    static void newConnection(){connection=UUID.randomUUID().toString();}
    static void disconnected(){connection="";}
    static String token(){return enabled()?connection:"";}
    protected void onServiceConnected(){
        if(!Identity.reader()){disableSelf();return;}
        allowed=getSharedPreferences("session",0).getBoolean("automatic",true);
        service=this;
    }
    public void onAccessibilityEvent(AccessibilityEvent e){} // No passive collection.
    public void onInterrupt(){if(pending!=null)pending.finish(false,"Вставка прервана.");}
    public void onDestroy(){
        if(service==this)service=null;
        onInterrupt();
        super.onDestroy();
    }
    private boolean interactive(){
        return getSystemService(PowerManager.class).isInteractive()
            && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }
    static boolean incoming(File file,String ticket){
        Notebook n=service;
        if(n==null || ticket.isEmpty() || !ticket.equals(token()) || !Home.image(file)
                || !n.interactive() || Looper.myLooper()==Looper.getMainLooper())return false;
        BitmapFactory.Options size=new BitmapFactory.Options();
        size.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(file.getPath(),size);
        if(size.outWidth<=0 || size.outHeight<=0 || (long)size.outWidth*size.outHeight>24000000)return false;
        Attempt a=n.new Attempt(file,ticket,size.outWidth,size.outHeight);
        n.ui.post(a::start);
        try{
            if(!a.completed.await(4,TimeUnit.SECONDS))a.expired.set(true);
        }catch(InterruptedException e){a.expired.set(true);Thread.currentThread().interrupt();}
        return a.clicked;
    }
    private static boolean notes(AccessibilityNodeInfo root){
        return root!=null && Home.STOCK.contentEquals(root.getPackageName()==null?"":root.getPackageName());
    }
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo root,String id){
        List<AccessibilityNodeInfo> items=root.findAccessibilityNodeInfosByViewId(Home.STOCK+":id/"+id);
        for(AccessibilityNodeInfo node:items)if(node.isVisibleToUser())return node;
        return null;
    }
    private static String label(AccessibilityNodeInfo root,String id){
        AccessibilityNodeInfo node=find(root,id);
        return node==null || node.getText()==null?"":node.getText().toString();
    }
    private static final class Editor {
        final Rect area=new Rect();
        final int window;
        final String name,page;
        Editor(AccessibilityNodeInfo root,AccessibilityNodeInfo surface){
            window=root.getWindowId();
            surface.getBoundsInScreen(area);
            name=label(root,"note_name");
            page=label(root,"title");
        }
        boolean same(Editor e){
            return e!=null && e.window==window && e.area.equals(area) && e.name.equals(name) && e.page.equals(page);
        }
    }
    private Editor editor(AccessibilityNodeInfo root){
        if(!notes(root))return null;
        AccessibilityNodeInfo surface=find(root,"surface_view");
        if(surface==null || !surface.isEnabled() || !surface.isVisibleToUser())return null;
        Editor e=new Editor(root,surface);
        if(e.area.width()<480 || e.area.height()<480 || e.name.isEmpty())return null;
        return e;
    }
    private Editor foreground(){
        if(!interactive())return null;
        for(AccessibilityWindowInfo w:getWindows()){
            if(w.isFocused() && w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION)
                return editor(w.getRoot());
        }
        return null;
    }
    // A keyboard or a floating control can cover the canvas while Notes still has focus.
    private boolean exposed(Editor expected,int x,int y){
        Rect bounds=new Rect();
        for(AccessibilityWindowInfo w:getWindows()){
            if(w.getId()==expected.window)return w.isFocused() && expected.same(editor(w.getRoot()));
            w.getBoundsInScreen(bounds);
            // BOOX keeps an unfocused zoom panel in the window list even after hiding it.
            if(bounds.contains(x,y) || w.isFocused())return false;
        }
        return false;
    }
    private final class Attempt {
        final File file;
        final String ticket;
        final int width,height;
        final long until=SystemClock.uptimeMillis()+3200;
        final CountDownLatch completed=new CountDownLatch(1);
        final AtomicBoolean expired=new AtomicBoolean();
        volatile boolean clicked;
        Editor target;
        int x,y;
        Attempt(File file,String ticket,int w,int h){
            this.file=file;this.ticket=ticket;width=w;height=h;
        }
        void finish(boolean ok,String message){
            if(completed.getCount()==0)return;
            if(pending==this)pending=null;
            clicked=ok;
            feedback=message;
            android.util.Log.i("Lectures","Insert: "+message);
            completed.countDown();
        }
        boolean valid(){
            return !expired.get() && completed.getCount()!=0 && SystemClock.uptimeMillis()<until
                && service==Notebook.this && ticket.equals(token()) && interactive();
        }
        void start(){
            try{
                if(pending!=null || !valid() || (target=foreground())==null){
                    finish(false,"Нет открытой страницы. Снимок во входящих.");return;
                }
                pending=this;
                Rect r=target.area;
                float scale=Math.min(1f,Math.min(.70f*r.width()/width,.70f*r.height()/height));
                x=r.centerX()-Math.round(width*scale/2);
                y=r.centerY()-Math.round(height*scale/2);
                if(!exposed(target,x,y)){finish(false,"Холст перекрыт. Снимок во входящих.");return;}
                getSystemService(ClipboardManager.class).setPrimaryClip(
                    ClipData.newUri(getContentResolver(),"Лекции",Files.uri(file)));
                ui.postDelayed(this::press,140);
            }catch(RuntimeException e){finish(false,"Не удалось подготовить вставку.");}
        }
        void press(){
            try{
                if(!valid() || !exposed(target,x,y)){finish(false,"Страница изменилась.");return;}
                Path path=new Path();
                path.moveTo(x,y);
                GestureDescription.StrokeDescription hold=new GestureDescription.StrokeDescription(path,0,
                    Math.max(750,ViewConfiguration.getLongPressTimeout()+200));
                boolean sent=dispatchGesture(new GestureDescription.Builder().addStroke(hold).build(),
                    new GestureResultCallback(){
                        public void onCompleted(GestureDescription d){ui.postDelayed(Attempt.this::paste,100);}
                        public void onCancelled(GestureDescription d){finish(false,"Нажатие отменено.");}
                    },ui);
                if(!sent)finish(false,"Нажатие недоступно.");
                else ui.postDelayed(()->finish(false,"Время вставки истекло."),3200);
            }catch(RuntimeException e){finish(false,"Страница недоступна.");}
        }
        void paste(){
            if(!valid()){finish(false,"Меню вставки недоступно.");return;}
            try{
                Editor now=null;
                AccessibilityNodeInfo popup=null;
                for(AccessibilityWindowInfo w:getWindows()){
                    if(w.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION)continue;
                    if(w.getId()==target.window)now=editor(w.getRoot());
                    else if(w.isFocused())popup=w.getRoot();
                }
                // A modal pop-up on BOOX hides its parent from getWindows().
                if(now!=null && !target.same(now)){finish(false,"Заметка изменилась.");return;}
                if(popup==null){ui.postDelayed(this::paste,120);return;}
                if(!notes(popup)){finish(false,"Открыто другое окно.");return;}
                AccessibilityNodeInfo item=menuItem(popup);
                if(item==null){finish(false,"Вставка здесь недоступна.");return;}
                boolean ok=valid() && item.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                finish(ok,ok?"Команда «Вставить» выполнена.":"Снимок во входящих.");
            }catch(RuntimeException e){finish(false,"Не удалось выбрать команду «Вставить».");}
        }
        // Never tap a guessed screen coordinate in the pop-up. Verify the exact command and location.
        AccessibilityNodeInfo menuItem(AccessibilityNodeInfo root){
            Rect menu=new Rect();
            root.getBoundsInScreen(menu);
            if(Math.abs(menu.left-x)>16 || Math.abs(menu.top-y)>16 || find(root,"list")==null)return null;
            for(String title:new String[]{"Вставить","Paste"}){
                for(AccessibilityNodeInfo text:root.findAccessibilityNodeInfosByText(title)){
                    if(!title.contentEquals(text.getText()==null?"":text.getText()) || !text.isEnabled()
                        || !(Home.STOCK+":id/title").equals(text.getViewIdResourceName()))continue;
                    AccessibilityNodeInfo button=text;
                    for(int i=0;i<4 && button!=null;i++,button=button.getParent()){
                        if(!button.isClickable())continue;
                        Rect bounds=new Rect();button.getBoundsInScreen(bounds);
                        if(button.isVisibleToUser() && button.isEnabled() && notes(button)
                            && bounds.width()<target.area.width()*.6 && bounds.height()<target.area.height()*.18
                            && (Home.STOCK+":id/list_item").equals(button.getViewIdResourceName())
                            && menu.contains(bounds))
                            return button;
                        break;
                    }
                }
            }
            return null;
        }
    }
}
