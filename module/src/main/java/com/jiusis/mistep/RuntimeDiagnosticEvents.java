package com.jiusis.mistep;

import android.content.*;
import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.*;

/** Bounded state events; never captures MotionEvent, credentials or frame buffers. */
final class RuntimeDiagnosticEvents {
    private static final ScheduledExecutorService IO=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"MiStep-diagnostic-events");t.setDaemon(true);return t;});
    private static final StringBuilder events=new StringBuilder();
    private static String marker="",boot="UNKNOWN",role="",request="NONE";
    private static File directory;
    private static boolean pending,initialized;
    // A5 dedup/flush-merge state (all guarded by the class lock).
    private static String lastText;
    private static int repeatCount;
    // v1.0.52: lines not yet appended to the persistent history file.
    private static final StringBuilder pendingHistory=new StringBuilder();
    private static String writtenIdentity,writtenBody;
    static synchronized void loaded(String text) { if(text.startsWith("=== attached to ")){marker=text;flushSoon();} }
    static synchronized void initialize(Context context,boolean server) {
        if(initialized)return;initialized=true;role=server?"system_server":"com.android.systemui";
        directory=server?new File("/data/system/mistep-diagnostics"):new File(context.createDeviceProtectedStorageContext().getFilesDir(),"mistep-diagnostics");
        // Prune last boot's history before anything appends; the single
        // IO thread keeps prune ahead of every flush submitted later.
        IO.execute(RuntimeDiagnosticEvents::pruneHistory);
        IO.execute(()->{try{String id=Files.readString(new File("/proc/sys/kernel/random/boot_id").toPath()).trim();synchronized(RuntimeDiagnosticEvents.class){boot=id;flushSoon();}}catch(Exception ignored){}});
        event("PROCESS_CONTEXT_READY");
        try { IntentFilter filter=new IntentFilter();filter.addAction(Intent.ACTION_SCREEN_OFF);filter.addAction(Intent.ACTION_SCREEN_ON);filter.addAction(Intent.ACTION_USER_PRESENT);
            context.registerReceiver(new BroadcastReceiver(){public void onReceive(Context c,Intent i){
                String state="";
                try {android.os.PowerManager p=c.getSystemService(android.os.PowerManager.class);
                    android.app.KeyguardManager k=c.getSystemService(android.app.KeyguardManager.class);
                    state=" interactive="+p.isInteractive()+" keyguardLocked="+k.isKeyguardLocked()
                            +" zoom="+android.provider.Settings.Global.getString(c.getContentResolver(),"mistep_zoom");
                }catch(Exception ignored){}
                event("LIFECYCLE action="+i.getAction()+state);
            }},filter,Context.RECEIVER_NOT_EXPORTED);
        } catch(Exception e){event("LIFECYCLE_RECEIVER_FAILED "+e);}
    }
    /** Events that must never be collapsed away, however often they repeat. */
    private static boolean critical(String text) {
        String up=text.toUpperCase(java.util.Locale.ROOT);
        return up.contains("FAILED")||up.contains("REQUEST_")||up.contains("LIFECYCLE")
                ||up.contains("PROCESS_")||up.contains("REFUSED")||up.contains("TIMEOUT")
                ||up.contains("ERROR")||up.contains("UNAVAILABLE")||up.contains("EXCEPTION")
                ||up.contains("LOCK DIAG")||up.contains("SIDE PAGE DIAG")
                ||up.contains("RECONCILE")||up.contains("STUCK")||up.contains("LOCK SEGMENT");
    }
    private static void appendLine(String text) {
        String line="epochMs="+System.currentTimeMillis()+" elapsedMs="+SystemClock.elapsedRealtime()+" uptimeMs="+SystemClock.uptimeMillis()+" requestId="+request+" "+text.replace('\n',' ')+"\n";
        events.append(line);
        if(events.length()>65536)events.delete(0,events.length()-65536);
        pendingHistory.append(line);
    }
    /** Materialise collapsed repeats as one summary line; count is preserved. */
    private static void flushRepeatsLocked() {
        if(repeatCount<=0)return;
        int count=repeatCount;repeatCount=0;
        appendLine("REPEATED x"+count+" "+lastText);
    }
    static synchronized void event(String text) {
        if(text.length()>1800)text=text.substring(0,1800);
        // A5: consecutive repeats of a non-critical periodic line collapse
        // into a counted summary (emitted before the next distinct event
        // and at every flush), instead of one line + one file rewrite per
        // repeat. Critical events are always appended verbatim.
        if(!critical(text)&&text.equals(lastText)) { repeatCount++;flushSoon();return; }
        flushRepeatsLocked();
        appendLine(text);
        lastText=critical(text)?null:text;
        // Lock/lifecycle lines flush immediately: a freeze or reboot
        // right after must still find them on disk.
        if(critical(text))IO.execute(RuntimeDiagnosticEvents::flush);else flushSoon();
    }
    static synchronized void request(String token, boolean start,String bootId) {
        if(token==null||!token.matches("[a-f0-9]{32}"))return;
        if(bootId!=null&&bootId.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")) {boot=bootId;flushSoon();}
        if(start){request=token;event("REQUEST_BEGIN");}
        else if(request.equals(token)){event("REQUEST_END");request="NONE";}
    }
    static void fromHostLog(String text) {
        loaded(text);String low=text.toLowerCase(java.util.Locale.ROOT);
        if(low.contains("zoom")||low.contains("lock")||low.contains("retain")||low.contains("restor")||low.contains("failed")||low.contains("unavailable")||low.contains("refused")||low.contains("timeout")||low.contains("side page diag")||low.contains("unlock")||low.contains("reconcile")||low.contains("back ")
                ||low.contains("bottom home")||low.contains("bottom swipe")||low.contains("bottom hold")||low.contains("recentapps")||low.contains("homekey")||low.contains("pill touch")||low.contains("pill button")||low.contains("pill spy")||low.contains("pill insets")||low.contains("drag side swap"))event(text);
    }
    private static synchronized void flushSoon() { if(pending||directory==null)return;pending=true;IO.schedule(RuntimeDiagnosticEvents::flush,500,TimeUnit.MILLISECONDS); }
    private static void flush() {
        File dir;String identity,body,history;boolean identityChanged,bodyChanged;
        synchronized(RuntimeDiagnosticEvents.class){
            pending=false;flushRepeatsLocked();dir=directory;
            history=pendingHistory.toString();pendingHistory.setLength(0);
            identity="role="+role+"\npid="+android.os.Process.myPid()+"\nuid="+android.os.Process.myUid()+"\nbootId="+boot+"\n"+marker+"\n";body=events.toString();
            // A5: merge redundant flushes -- identical content is not
            // rewritten (boot-id/marker/event triggers often land together
            // or repeat with nothing new). Any real change still writes.
            identityChanged=!identity.equals(writtenIdentity);
            bodyChanged=identityChanged||!body.equals(writtenBody);
            if(dir!=null&&bodyChanged){writtenIdentity=identity;writtenBody=body;}
        }
        if(dir==null){synchronized(RuntimeDiagnosticEvents.class){pendingHistory.insert(0,history);}return;}
        try{if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("mkdirs "+dir);
            if(!history.isEmpty())try{appendHistory(dir,history);}
            catch(Exception appendFailed){
                synchronized(RuntimeDiagnosticEvents.class){pendingHistory.insert(0,history);}
            }
            if(!bodyChanged)return;
            if(identityChanged)write(dir,"loaded.txt",identity);
            write(dir,"events.txt",identity+"BOUNDED_RECENT_EVENTS maxChars=65536; earlier events may be overwritten\n"+body);
        }catch(Exception ignored){
            // Write failed: forget the snapshot so the next flush retries
            // instead of believing this content reached disk.
            synchronized(RuntimeDiagnosticEvents.class){
                if(identity.equals(writtenIdentity)&&body.equals(writtenBody)){
                    writtenIdentity=null;writtenBody=null;
                }
            }
        }
    }
    /** Append-only history, rotated at 512KB keeping one previous
     * segment (~1MB total, ~7 days pruned at process start). Survives
     * process death and reboot, unlike the in-memory ring. */
    private static void appendHistory(File dir,String text) throws Exception {
        File file=new File(dir,"history.txt");
        if(file.length()>LockLogHistory.MAX_CHARS){
            File previous=new File(dir,"history.1.txt");previous.delete();
            if(!file.renameTo(previous))throw new IOException("rotate history");
        }
        try(FileOutputStream out=new FileOutputStream(file,true)){
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
    }
    private static void pruneHistory() {
        File dir;synchronized(RuntimeDiagnosticEvents.class){dir=directory;}
        if(dir==null)return;
        for(String name:new String[]{"history.txt","history.1.txt"}){
            File file=new File(dir,name);if(!file.isFile())continue;
            try{
                String text=new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8);
                String pruned=LockLogHistory.prune(text,System.currentTimeMillis(),
                        LockLogHistory.MAX_AGE_MS,LockLogHistory.MAX_CHARS);
                if(!pruned.equals(text))write(dir,name,pruned);
            }catch(Exception ignored){}
        }
    }
    private static void write(File dir,String name,String text) throws Exception {File temp=new File(dir,name+".tmp");try(FileOutputStream out=new FileOutputStream(temp)){out.write(text.getBytes(StandardCharsets.UTF_8));}if(!temp.renameTo(new File(dir,name))){temp.delete();throw new IOException("rename "+name);}}
}
