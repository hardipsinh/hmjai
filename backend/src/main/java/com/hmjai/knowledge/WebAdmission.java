package com.hmjai.knowledge;

import com.hmjai.ApiException;
import com.hmjai.security.Actor;
import java.util.HashMap;
import java.util.Map;

/** One shared admission boundary; capacity remains occupied until network tasks actually exit. */
final class WebAdmission {
    private record Window(long expires,int count) { }
    private final Map<String,Window> windows=new HashMap<>();
    private int active;
    final class Lease implements AutoCloseable {
        private boolean closed;
        @Override public void close() { synchronized(WebAdmission.this) { if(!closed) { closed=true;active--; } } }
    }
    synchronized Lease enter(Actor actor,String clientAddress,WebSettings.Config config) {
        if(active>=Math.clamp(config.maxConcurrent(),1,4))
            throw rejected("Public web acquisition is busy; retry shortly");
        long now=System.currentTimeMillis();
        windows.entrySet().removeIf(entry->entry.getValue().expires()<=now);
        if(windows.size()>10_000) throw rejected("Public web admission is busy; retry shortly");
        String identity="identity:"+actor.id();
        int limit=actor.guest()?config.guestLimit():config.userLimit();
        long duration=1000L*(actor.guest()?config.guestWindowSeconds():config.userWindowSeconds());
        String ip=actor.guest()?"guest-ip:"+(clientAddress==null||clientAddress.isBlank()?"unknown":clientAddress):null;
        check(identity,limit);
        if(ip!=null) check(ip,config.guestLimit());
        increment(identity,now,duration);
        if(ip!=null) increment(ip,now,1000L*config.guestWindowSeconds());
        active++;
        return new Lease();
    }
    private void check(String key,int limit) {
        Window current=windows.get(key);
        if(current!=null && current.count()>=limit) throw rejected("Public web request rate limit reached; retry after the current window");
    }
    private void increment(String key,long now,long duration) {
        Window current=windows.get(key);
        windows.put(key,current==null?new Window(now+duration,1):new Window(current.expires(),current.count()+1));
    }
    private ApiException rejected(String message) { return new ApiException("WEB_RATE_LIMIT",message,429); }
}
