package emotes;

import java.sql.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.nio.charset.StandardCharsets;
import com.google.gson.*;
import static emotes.PrivateValidation.fail;

/** Every private read and write resolves the owner in its own transaction. */
public final class PrivateService {
    private final EmoteDb.Factory factory;
    private static final Gson JSON=new Gson();
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);
    public PrivateService(){this(EmoteDb::open);}
    public PrivateService(EmoteDb.Factory factory){this.factory=factory;}
    static void owner(Connection c,String username,String role)throws SQLException {
        if("guest".equals(role)||"Guest User".equals(username))throw fail(403,"GUEST_RESTRICTED");
        EmoteService.access(c,username,role);
    }
    static Map<String,String> query(String raw,Set<String> allowed) {
        Map<String,String> f=new HashMap<>();
        try {if(raw!=null&&!raw.isEmpty())for(String pair:raw.split("&",-1)){String[] kv=pair.split("=",2);String k=EmoteQuery.decode(kv[0]),v=EmoteQuery.decode(kv.length==2?kv[1]:"");if(!allowed.contains(k)||f.putIfAbsent(k,v)!=null)throw fail(400,"INVALID_QUERY");}}
        catch(IllegalArgumentException e){throw fail(400,"INVALID_QUERY");}return f;
    }
    static String id(String id){if(id==null||!id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))throw fail(400,"INVALID_QUERY");return id;}
    public Object list(String username,String role,String raw) {
        Map<String,String> f=query(raw,Set.of("q","limit","offset"));String q=f.getOrDefault("q","");if(q.codePointCount(0,q.length())>100)throw fail(400,"INVALID_QUERY");
        int limit=PrivateValidation.number(f.getOrDefault("limit","60"),1,100,"INVALID_QUERY"),offset=PrivateValidation.number(f.getOrDefault("offset","0"),0,500,"INVALID_QUERY");
        return transaction(false,c->{
            owner(c,username,role);String where="owner_id=? COLLATE BINARY AND (name LIKE ? ESCAPE '\\' OR instr(value,?)>0)";
            List<Object> args=List.of(username,"%"+q.replace("\\","\\\\").replace("%","\\%").replace("_","\\_")+"%",q);long total;
            try(PreparedStatement p=c.prepareStatement("SELECT count(*) FROM emote_user_entry WHERE "+where)){CatalogDao.bind(p,args);try(ResultSet rs=p.executeQuery()){rs.next();total=rs.getLong(1);}}
            List<Object> rows=new ArrayList<>();try(PreparedStatement p=c.prepareStatement("SELECT * FROM emote_user_entry WHERE "+where+" ORDER BY updated_at DESC,id ASC LIMIT ? OFFSET ?")){CatalogDao.bind(p,args);p.setInt(4,limit);p.setInt(5,offset);try(ResultSet rs=p.executeQuery()){while(rs.next())rows.add(row(rs));}}
            return Map.of("items",rows,"total",total,"limit",limit,"offset",offset,"hasMore",(long)offset+limit<total);
        });
    }
    public Object save(String username,String role,String target,PrivateValidation.Input input) {
        if(target!=null)id(target);
        return transaction(true,c->{
            owner(c,username,role);Map<String,Object> previous=target==null?null:find(c,username,target);
            if(previous!=null){int revision=(Integer)previous.get("revision");if(revision!=input.revision())throw fail(409,"REVISION_CONFLICT");if(revision==Integer.MAX_VALUE)throw fail(409,"REVISION_EXHAUSTED");}
            String hash=CatalogSeed.sha(input.value().getBytes(StandardCharsets.UTF_8));
            try(PreparedStatement p=c.prepareStatement("SELECT id,value FROM emote_user_entry WHERE owner_id=? COLLATE BINARY AND value_hash=?")){
                p.setString(1,username);p.setString(2,hash);try(ResultSet rs=p.executeQuery()){if(rs.next()){
                    if(!Arrays.equals(input.value().getBytes(StandardCharsets.UTF_8),rs.getString("value").getBytes(StandardCharsets.UTF_8)))throw fail(503,"VALUE_HASH_COLLISION");
                    if(!rs.getString("id").equals(target))throw fail(409,"DUPLICATE_VALUE");
                }}
            }
            if(target==null)try(PreparedStatement p=c.prepareStatement("SELECT count(*) FROM emote_user_entry WHERE owner_id=? COLLATE BINARY")){p.setString(1,username);try(ResultSet rs=p.executeQuery()){rs.next();if(rs.getInt(1)>=500)throw fail(429,"QUOTA_EXCEEDED");}}
            String key=target==null?UUID.randomUUID().toString():target,now=TIME.format(Instant.now());
            if(target==null)try(PreparedStatement p=c.prepareStatement("INSERT INTO emote_user_entry(id,owner_id,name,value,value_hash,kind,category_id,tags_json,created_at,updated_at,revision) VALUES(?,?,?,?,?,?,?,?,?,?,1)")){
                CatalogDao.bind(p,List.of(key,username,input.name(),input.value(),hash,input.kind(),input.categoryId(),JSON.toJson(input.tags()),now,now));p.executeUpdate();
            }else try(PreparedStatement p=c.prepareStatement("UPDATE emote_user_entry SET name=?,value=?,value_hash=?,kind=?,category_id=?,tags_json=?,updated_at=?,revision=revision+1 WHERE owner_id=? COLLATE BINARY AND id=? AND revision=?")){
                CatalogDao.bind(p,List.of(input.name(),input.value(),hash,input.kind(),input.categoryId(),JSON.toJson(input.tags()),now,username,key,input.revision()));if(p.executeUpdate()!=1)throw fail(409,"REVISION_CONFLICT");
            }
            return find(c,username,key);
        });
    }
    public Object delete(String username,String role,String target,int revision) {
        id(target);if(revision<1)throw fail(400,"INVALID_QUERY");
        return transaction(true,c->{owner(c,username,role);Map<String,Object> previous=find(c,username,target);if((Integer)previous.get("revision")!=revision)throw fail(409,"REVISION_CONFLICT");
            try(PreparedStatement p=c.prepareStatement("DELETE FROM emote_user_entry WHERE owner_id=? COLLATE BINARY AND id=? AND revision=?")){p.setString(1,username);p.setString(2,target);p.setInt(3,revision);if(p.executeUpdate()!=1)throw fail(409,"REVISION_CONFLICT");}return Map.of("id",target);
        });
    }
    private static Map<String,Object> find(Connection c,String owner,String id)throws SQLException {
        try(PreparedStatement p=c.prepareStatement("SELECT * FROM emote_user_entry WHERE owner_id=? COLLATE BINARY AND id=?")){p.setString(1,owner);p.setString(2,id);try(ResultSet rs=p.executeQuery()){if(!rs.next())throw fail(404,"NOT_FOUND");return row(rs);}}
    }
    private static Map<String,Object> row(ResultSet rs)throws SQLException {
        Map<String,Object> row=new LinkedHashMap<>();for(String key:List.of("id","name","value","kind"))row.put(key,rs.getString(key));row.put("categoryId",rs.getString("category_id"));row.put("tags",JsonParser.parseString(rs.getString("tags_json")));row.put("createdAt",rs.getString("created_at"));row.put("updatedAt",rs.getString("updated_at"));row.put("revision",rs.getInt("revision"));return row;
    }
    @FunctionalInterface interface Work {Object run(Connection c)throws SQLException;}
    private Object transaction(boolean write,Work work){try(Connection c=factory.open()){EmoteDb.configure(c);return EmoteDb.transaction(c,write,()->work.run(c));}catch(EmoteService.Failure e){throw e;}catch(SQLException|RuntimeException e){throw fail(503,"DB_UNAVAILABLE");}}
}
