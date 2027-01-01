package common;

import jakarta.servlet.annotation.WebListener;
import jakarta.servlet.http.*;
import java.util.concurrent.ConcurrentHashMap;

/** Tracks only live sessions; account removal invalidates every known session for that identity. */
@WebListener
public final class AccountSessions implements HttpSessionAttributeListener,HttpSessionListener {
    private static final ConcurrentHashMap<HttpSession,String> OWNERS=new ConcurrentHashMap<>();
    @Override public void attributeAdded(HttpSessionBindingEvent event){update(event);}
    @Override public void attributeReplaced(HttpSessionBindingEvent event){update(event);}
    @Override public void attributeRemoved(HttpSessionBindingEvent event){if(event.getName().equals("username"))OWNERS.remove(event.getSession());}
    @Override public void sessionDestroyed(HttpSessionEvent event){OWNERS.remove(event.getSession());}
    private void update(HttpSessionBindingEvent event){if(event.getName().equals("username")){Object owner=event.getSession().getAttribute("username");if(owner instanceof String s && !s.equals("Guest User"))OWNERS.put(event.getSession(),s);else OWNERS.remove(event.getSession());}}
    public static void invalidate(String owner){invalidateOthers(owner,null);}
    /** Signs the account out everywhere except in the session to keep. */
    public static void invalidateOthers(String owner,HttpSession keep){String keepId=keep==null?null:keep.getId();OWNERS.forEach((session,name)->{if(name.equals(owner)&&!session.getId().equals(keepId)){OWNERS.remove(session);try{session.invalidate();}catch(IllegalStateException ignored){/* Already invalidated by a concurrent logout. */}}});}
}
