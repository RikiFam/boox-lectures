package ru.lectures.bridge;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class Home extends Activity {
    static final int PAPER=0xfffffdf7, INK=0xff162f2b, TEAL=0xff155246, RUST=0xff963c13;
    static final String STOCK="com.onyx.android.note";
    static final int CAMERA=10, PICK=11, NOTIFY=12, SAVE=13, TREE=14, REVIEW=15;
    static final ExecutorService IO=Executors.newSingleThreadExecutor();
    final boolean book=Identity.reader();
    final Handler handler=new Handler(Looper.getMainLooper());
    ParcelStore store;
    LinearLayout page, rows;
    TextView state, hint, headline, report;
    Button toggle, browse, lecture;
    TextView lectureState;
    String captureId;
    boolean editShot;
    int catalogRevision=Library.revision;
    String last="";
    boolean ready, waitingForDelivery;
    File save;
    final Runnable tick=new Runnable() {
        public void run(){ refresh(); handler.postDelayed(this,1400); }
    };

    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        getWindow().setStatusBarColor(INK);
        getWindow().setNavigationBarColor(PAPER);
        store=new ParcelStore(getFilesDir());
        ScrollView scroll=new ScrollView(this);
        scroll.setBackgroundColor(PAPER);
        page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(22),dp(25),dp(22),dp(38));
        scroll.addView(page);
        setContentView(scroll);
        label(page,book?"BOOX   /   ПРИЁМ СНИМКОВ":"XPERIA   /   КАМЕРА И АРХИВ",13,TEAL,true);
        TextView title=label(page,"Лекции",37,INK,true);
        title.setTypeface(Typeface.SERIF,Typeface.BOLD);
        state=label(page,"Проверяю сопряжение…",17,TEAL,true);
        toggle=button(page,"Начать обмен",false,v->{
            if (Exchange.running) {
                getSharedPreferences("session",0).edit().putBoolean("resume",false).apply();
                stopService(new Intent(this,Exchange.class));
            } else prepare(true);
        });
        if(!book) {
            button(page,"Снять и сразу отправить",true,v->camera(false));
            button(page,"Снять и отредактировать",false,v->camera(true));
        }
        else lecture=button(page,"Вставка в открытую заметку",true,v->toggleInsertion());
        lectureState=label(page,"",15,TEAL,true);
        button(page,book?"Отправить файлы на Xperia":"Выбрать снимки и файлы",false,v->pick());
        browse=button(page,book?"Выбрать папку выгрузки":"Забрать лекции с BOOX",false,v->{
            if(book) folderMenu();
            else if(Exchange.linked) Library.request(Collections.emptyList());
            else {begin();message("Дождись надписи «BOOX на связи» и нажми ещё раз.");}
        });
        report=label(page,"",14,TEAL,false);
        hint=label(page,book?"Для ручной вставки нажми на снимок в списке. Поделиться блокнотом можно из меню «Заметок»."
            :"Открой нужную страницу на BOOX. Если вставить фото не получится, оно останется во входящих на книге.",15,INK,false);
        headline=label(page,book?"Получено":"Получено с BOOX",21,INK,true);
        rows=new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        page.addView(rows);
        if(bundle==null) {
            handle(getIntent());
            prepare(getSharedPreferences("session",0).getBoolean("resume",true));
        } else {
            String name=bundle.getString("save");
            if(name!=null) save=new File(store.in,name);
            captureId=bundle.getString("captureId");
            editShot=bundle.getBoolean("edit");
            prepare(getSharedPreferences("session",0).getBoolean("resume",true));
        }
    }
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        if(save!=null)b.putString("save",save.getName());
        b.putString("captureId",captureId);
        b.putBoolean("edit",editShot);
    }
    protected void onResume(){super.onResume();handler.post(tick);}
    protected void onPause(){handler.removeCallbacks(tick);super.onPause();}
    private int dp(int d){return Math.round(d*getResources().getDisplayMetrics().density);}
    private TextView label(LinearLayout parent,String text,int size,int color,boolean bold){
        TextView l=new TextView(this);
        l.setText(text); l.setTextSize(size);l.setTextColor(color);
        l.setPadding(0,dp(9),0,dp(7));l.setLineSpacing(dp(2),1f);
        if(bold)l.setTypeface(Typeface.DEFAULT_BOLD);
        parent.addView(l);return l;
    }
    static Button action(Context context,String text,boolean primary,View.OnClickListener tap){
        Button b=new Button(context);
        float density=context.getResources().getDisplayMetrics().density;
        b.setText(text);b.setAllCaps(false);b.setTextSize(17);b.setTextColor(primary?Color.WHITE:INK);
        int x=Math.round(13*density),y=Math.round(11*density);
        b.setMinHeight(Math.round(52*density));b.setPadding(x,y,x,y);
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(primary?TEAL:Color.WHITE);bg.setStroke(Math.round(density),TEAL);bg.setCornerRadius(10*density);
        b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x447f9a94),bg,null));
        b.setOnClickListener(tap);
        return b;
    }
    private Button button(LinearLayout parent,String text,boolean primary,View.OnClickListener tap){
        Button b=action(this,text,primary,tap);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,dp(6),0,dp(6));
        parent.addView(b,lp);return b;
    }
    void prepare(boolean start){
        IO.execute(()->{
            try {
                boolean paired=Identity.open(this)!=null;
                runOnUiThread(()->{
                    ready=paired;
                    if(!ready){state.setText("Нужно первое сопряжение по USB");toggle.setText("Проверить сопряжение");}
                    else if(start) begin();
                    refresh();
                });
            }catch(Exception e){problem(e);}
        });
    }
    private void begin(){
        if (!ready || Exchange.running) return;
        getSharedPreferences("session",0).edit().putBoolean("resume",true).apply();
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},NOTIFY);
        } else startForegroundService(new Intent(this,Exchange.class));
    }
    public void onRequestPermissionsResult(int code,String[] p,int[] result) {
        super.onRequestPermissionsResult(code,p,result);
        if (code==NOTIFY && ready && !Exchange.running) startForegroundService(new Intent(this,Exchange.class));
    }
    void refresh(){
        File[] in=ParcelStore.list(store.in), sent=ParcelStore.list(store.sent), out=ParcelStore.list(store.out);
        if(waitingForDelivery && out.length==0 && sent.length>0){
            waitingForDelivery=false;
            hint.setText((book?"Xperia получила файл   ":"BOOX получил файл   ")+ParcelStore.title(sent[0]));
        }
        if(book){
            lecture.setText(!Notebook.available()?"Настроить автовставку":Notebook.enabled()
                ?"Отключить автовставку":"Включить автовставку");
            lectureState.setText((Notebook.enabled()
                ?"Фото вставляется в открытую заметку и заменяет буфер обмена. "
                :"Снимки остаются во входящих. ")+Notebook.feedback);
            String tree=Library.folder(this);
            if(!tree.isEmpty()){
                browse.setText("Папка выгрузки");
                report.setText("Открыто для Xperia   "+DocumentsContract.getTreeDocumentId(Uri.parse(tree)));
            }else{
                browse.setText("Выбрать папку выгрузки");
                report.setText("Открой папку note, чтобы забирать с телефона экспортированные лекции.");
            }
        }else{
            lectureState.setText(!Notebook.remote.isEmpty() && Exchange.linked
                ?"Автовставка в открытую заметку BOOX":"Для автовставки включи её в «Лекциях» на BOOX");
            report.setText(Library.report);
            report.setVisibility(Library.report.isEmpty()?View.GONE:View.VISIBLE);
            browse.setEnabled(!Library.busy);
            if(catalogRevision!=Library.revision && !isFinishing() && !isDestroyed() && hasWindowFocus()){
                catalogRevision=Library.revision;
                if(!Library.catalog.isEmpty()) showCatalog(Library.catalog);
            }
        }
        if(ready) {
            String s=Exchange.status+"   ·   В очереди "+out.length;
            if(!state.getText().toString().equals(s))state.setText(s);
            state.setTextColor(Exchange.linked?TEAL:RUST);
            toggle.setText(Exchange.running?"Остановить обмен":"Начать обмен");
        }
        String id=in.length+"."+out.length+"."+sent.length;
        if(id.equals(last))return;
        last=id;
        rows.removeAllViews();
        headline.setText((book?"Получено":"Получено с BOOX")+(in.length==0?"":"  ·  "+in.length));
        if(in.length==0) label(rows,"Здесь появятся файлы со второго устройства.",15,INK,false);
        if(!book && in.length>0){
            button(rows,"Сохранить в «Загрузки»",false,v->saveMany(in));
            label(rows,"Выбранные файлы скопируются в «Загрузки / Лекции» на телефоне.",14,TEAL,false);
        }
        int shown=0;
        for(File f:in){
            if(++shown>visibleLimit)break;
            String action=book&&image(f)?"Вставить":f.getName().endsWith(".note")?"Оригинал BOOX":"Открыть";
            Button row=button(rows,ParcelStore.title(f)+"\n"+action+"   ·   "+Math.max(1,f.length()/1024)+" КБ",false,v->open(f));
            row.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
            row.setOnLongClickListener(v->{options(f);return true;});
        }
        if(in.length>visibleLimit)button(rows,"Показать ещё",false,v->{visibleLimit+=30;last="";refresh();});
        if(in.length>0)label(rows,"Удерживай файл, чтобы сохранить копию или поделиться.",14,TEAL,false);
        if(out.length>0) {
            label(rows,"Ждут отправки",18,INK,true);
            for(int i=0;i<Math.min(out.length,8);i++)label(rows,ParcelStore.title(out[i]),15,RUST,false);
        }
        if(sent.length>0)label(rows,"Доставлено  ·  "+sent.length+"\n"+ParcelStore.title(sent[0]),15,TEAL,false);
    }
    private void toggleInsertion(){
        if(!Notebook.available()){
            new AlertDialog.Builder(this).setTitle("Вставка в открытую заметку")
                .setMessage("В специальных возможностях BOOX включи «Лекции · Вставка в заметку». При получении снимка приложение заменит буфер обмена, выполнит долгое нажатие на холсте и выберет «Вставить».")
                .setPositiveButton("Настройки",(d,w)->{
                    try{startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));}
                    catch(ActivityNotFoundException e){message("Открой раздел «Специальные возможности» в настройках Android.");}
                }).setNegativeButton("Отмена",null).show();
        }else{
            Notebook.enable(!Notebook.enabled());
            refresh();
        }
    }
    private void folderMenu(){
        boolean has=!Library.folder(this).isEmpty();
        AlertDialog.Builder dlg=new AlertDialog.Builder(this).setTitle("Выгрузка на Xperia")
            .setMessage("Телефон сможет видеть и забирать PDF, .note и изображения в выбранном каталоге и его подпапках. Выбирай только папку с лекциями. Оригиналы останутся на книге.")
            .setNegativeButton("Отмена",null)
            .setPositiveButton(has?"Сменить":"Выбрать",(d,w)->{
                Intent it=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                    .putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                        DocumentsContract.buildDocumentUri("com.android.externalstorage.documents","primary:note"));
                startActivityForResult(it,TREE);
            });
        if(has)dlg.setNeutralButton("Закрыть доступ",(d,w)->{Library.choose(this,null);refresh();});
        dlg.show();
    }
    interface Selected {void apply(boolean[] choices);}
    private void chooseMany(String name,String[] names,String action,Selected selected){
        boolean[] flags=new boolean[names.length];
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(name)
            .setMultiChoiceItems(names,flags,(d,which,checked)->flags[which]=checked)
            .setNeutralButton("Все",null).setNegativeButton("Отмена",null)
            .setPositiveButton(action,(d,w)->selected.apply(flags)).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
            boolean all=true;
            for(boolean flag:flags)if(!flag)all=false;
            for(int i=0;i<flags.length;i++){flags[i]=!all;dialog.getListView().setItemChecked(i,!all);}
            ((Button)v).setText(all?"Все":"Снять");
        }));
        dialog.show();
    }
    private void showCatalog(List<Library.Item> items){
        String[] names=new String[items.size()];
        for(int i=0;i<names.length;i++){
            Library.Item item=items.get(i);
            names[i]=item.path+"\n"+Math.max(1,item.size/1024)+" КБ";
        }
        chooseMany("Экспорт с BOOX",names,"Забрать",flags->{
            List<String> keys=new ArrayList<>();
            for(int i=0;i<flags.length;i++) if(flags[i])keys.add(items.get(i).key);
            if(!keys.isEmpty()) Library.request(keys);
        });
    }
    private void saveMany(File[] in){
        String[] names=new String[in.length];
        for(int i=0;i<in.length;i++)names[i]=ParcelStore.title(in[i]);
        chooseMany("Загрузки / Лекции",names,"Сохранить",flags->IO.execute(()->{
            int ok=0,bad=0;
            for(int i=0;i<flags.length;i++)if(flags[i]){
                try {Library.download(this,in[i]);ok++;} catch(Exception e){bad++;}
            }
            message("В «Загрузки / Лекции» сохранено   "+ok+(bad==0?"":". Ошибок   "+bad));
        }));
    }
    static boolean image(File f){
        try{return ParcelStore.mime(f.getName()).startsWith("image/");}catch(IOException e){return false;}
    }
    private void options(File f){
        new AlertDialog.Builder(this).setTitle(ParcelStore.title(f)).setItems(
            new String[]{"Сохранить копию","Поделиться"},(dlg,which)->{
                try {
                    String mime=ParcelStore.mime(f.getName());
                    if(which==0){
                        save=f;
                        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(mime)
                            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,ParcelStore.title(f)),SAVE);
                    } else {
                        Uri u=Files.uri(f);
                        Intent send=new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM,u)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        send.setClipData(ClipData.newRawUri("file",u));
                        startActivity(Intent.createChooser(send,"Поделиться"));
                    }
                }catch(Exception e){problem(e);}
            }).show();
    }
    void open(File f){
        if(!f.isFile())return;
        try {
            String mime=ParcelStore.mime(f.getName());
            Uri u=Files.uri(f);
            if(mime.equals("application/note")) {
                options(f);
                return;
            }
            Intent it=new Intent(Intent.ACTION_VIEW).setDataAndType(u,mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            it.setClipData(ClipData.newRawUri("lecture",u));
            if(book && image(f))it.setPackage(STOCK);
            startActivity(it);
        }catch(Exception e){problem(e);}
    }
    private void pick(){
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        startActivityForResult(intent,PICK);
    }
    private void camera(boolean edit){
        if(captureId!=null)return;
        try{
            editShot=edit;
            captureId=Files.id();
            Uri u=Files.uri(Files.temp(this,"camera",captureId));
            Intent it=new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT,u)
                .addFlags(Files.GRANTS);
            it.setClipData(ClipData.newRawUri("camera",u));
            startActivityForResult(it,CAMERA);
        }catch(Exception e){captureId=null;problem(e);}
    }
    private void captured(int request,int result){
        String id=captureId, session=Notebook.remote;
        if(id==null)return;
        File original=Files.temp(this,"camera",id);
        if(request==CAMERA)revokeUriPermission(Files.uri(original),Files.GRANTS);
        if(result==RESULT_OK && request==CAMERA && editShot && original.length()>0){
            startActivityForResult(new Intent(this,Review.class).putExtra("id",id),REVIEW);
            return;
        }
        captureId=null;
        if(result!=RESULT_OK){
            Files.discard(this,id);
            message("Отправка отменена");
            return;
        }
        File f=Files.temp(this,editShot?"ready":"camera",id);
        if(f.length()==0){
            Files.discard(this,id);
            message("Нет готового снимка. Попробуй снять ещё раз.");
            return;
        }
        begin();
        IO.execute(()->{
            try(InputStream src=new FileInputStream(f)){
                store.queue("Слайд "+stamp()+".jpg",src,session);
                Files.discard(this,id);
                queued("Снимок в очереди");
            }catch(Exception e){problem(e);}
        });
    }
    private List<Uri> uris(Intent it){
        List<Uri> result=new ArrayList<>();
        ClipData clips=it.getClipData();
        if (clips!=null) {
            for(int i=0;i<clips.getItemCount();i++)result.add(clips.getItemAt(i).getUri());
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(it.getAction())) {
            ArrayList<Uri> parts=it.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if(parts!=null)result.addAll(parts);
        } else result.add(it.getData()!=null?it.getData():it.getParcelableExtra(Intent.EXTRA_STREAM));
        result.removeIf(u->u==null||!"content".equals(u.getScheme())||Files.AUTH.equals(u.getAuthority()));
        return result;
    }
    private void handle(Intent intent){
        String action=intent.getAction();
        if(action==null)return;
        if(action.matches("[a-f0-9]{32}-[^/]+"))open(new File(store.in,action));
        else if(action.equals(Intent.ACTION_SEND)||action.equals(Intent.ACTION_SEND_MULTIPLE)){
            List<Uri> batch=uris(intent);
            if(batch.isEmpty()){hint.setText("Открой файл через «Выбрать»");return;}
            new AlertDialog.Builder(this).setTitle(book?"Передать на Xperia?":"Передать на BOOX?")
                .setMessage("Выбрано файлов   "+batch.size()).setPositiveButton("Передать",(d,w)->queue(batch))
                .setNegativeButton("Отмена",null).show();
        }
    }
    protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==CAMERA || request==REVIEW){captured(request,result);return;}
        if(result!=RESULT_OK)return;
        if(request==TREE && data!=null && data.getData()!=null){
            try{Library.choose(this,data.getData()); refresh();}catch(Exception e){problem(e);}
        }
        if(request==PICK && data!=null)queue(uris(data));
        if(request==SAVE && data!=null && save!=null){
            File source=save;
            IO.execute(()->{
                try (InputStream input=new FileInputStream(source); OutputStream dst=getContentResolver().openOutputStream(data.getData())) {
                    byte[] b=new byte[65536];for(int n;(n=input.read(b))!=-1;)dst.write(b,0,n);
                    message("Копия сохранена");
                }catch(Exception e){problem(e);}
            });
        }
    }
    String stamp(){return new java.text.SimpleDateFormat("dd.MM HH-mm-ss",Locale.ROOT).format(new Date());}
    private void queue(List<Uri> batch){
        String session=Notebook.remote;
        begin();
        IO.execute(()->{
            int ok=0;
            for(Uri u:batch) {
                try {
                    ContentResolver resolver=getContentResolver();
                    String name=null;
                    try(Cursor c=resolver.query(u,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                        if(c!=null&&c.moveToFirst())name=c.getString(0);
                    }
                    String type=resolver.getType(u);
                    if(name==null || !name.contains(".")){
                        String ext="image/jpeg".equals(type)?".jpg":"image/png".equals(type)?".png":"application/pdf".equals(type)?".pdf":".note";
                        name="Лекция "+stamp()+ext;
                    }
                    try(InputStream src=resolver.openInputStream(u)){store.queue(name,src,batch.size()==1?session:"");}
                    ok++;
                } catch(Exception e){problem(e);}
            }
            if(ok==batch.size())queued("Добавлено в очередь   "+ok);
        });
    }
    int visibleLimit=30;
    void queued(String s){runOnUiThread(()->{waitingForDelivery=true;hint.setText(s);refresh();});}
    void message(String s){runOnUiThread(()->{waitingForDelivery=false;hint.setText(s);refresh();});}
    void problem(Exception e){
        android.util.Log.w("Lectures",e.getClass().getName());
        message(e instanceof IOException && e.getMessage()!=null?e.getMessage():"Не удалось открыть файл или начать обмен");
    }
}
