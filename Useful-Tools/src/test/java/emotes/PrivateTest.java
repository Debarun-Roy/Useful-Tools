package emotes;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import com.google.gson.*;

class PrivateTest {
    @TempDir Path dir;
    Connection open()throws SQLException{return DriverManager.getConnection("jdbc:sqlite:"+dir.resolve("private.db"));}
    void sql(Connection c,String text)throws SQLException{try(Statement s=c.createStatement()){s.execute(text);}}
    long count(Connection c,String text)throws SQLException{try(Statement s=c.createStatement();ResultSet rs=s.executeQuery(text)){rs.next();return rs.getLong(1);}}
    PrivateService service(){return new PrivateService(this::open);}
    @BeforeEach void setup()throws Exception{try(Connection c=open()){EmoteMigration.migrate(c);PrivateMigration.migrate(c);sql(c,"INSERT INTO user_table(username,hashed_password) VALUES('A','fixture'),('B','fixture'),('admin','fixture')");sql(c,"UPDATE tool_toggles SET enabled=1 WHERE tool_path='/emote-utils'");}}
    PrivateValidation.Input input(String value,int revision){JsonObject o=new JsonObject();o.addProperty("name","  Fixture  ");o.addProperty("value",value);o.addProperty("kind","emoji");o.addProperty("categoryId","custom");if(revision>0)o.addProperty("revision",revision);return PrivateValidation.fields(o,revision>0);}
    JsonObject json(Object o){return new Gson().toJsonTree(o).getAsJsonObject();}
    JsonObject create(String owner,String value){return json(service().save(owner,"user",null,input(value,0)));}
    void failure(int status,String code,Runnable work){var e=assertThrows(EmoteService.Failure.class,work::run);assertEquals(status,e.status);assertEquals(code,e.code);}
    @Test void migrationIdempotenceAndNoCatalogDependency()throws Exception{
        try(Connection c=open()){PrivateMigration.migrate(c);assertEquals(3,count(c,"SELECT count(*) FROM emote_schema_migration"));assertEquals(0,count(c,"SELECT count(*) FROM emote_catalog_active"));assertTrue(AccountKey.compatible(c));EmoteDb.configure(c);assertThrows(SQLException.class,()->sql(c,"INSERT INTO emote_user_entry SELECT 'id','missing','name','x','"+"a".repeat(64)+"','ascii','custom','[]','now','now',1"));}
        assertEquals(1,create("A",":))").get("revision").getAsInt());
    }
    @Test void actualJsonJdbcRoundTripAndOwnerIsolation()throws Exception{
        String value="  e\u0301 \ud83d\udc4d\ud83c\udffd  ";JsonObject created=create("A",value);assertEquals(value,created.get("value").getAsString());assertEquals("Fixture",created.get("name").getAsString());assertFalse(created.has("owner_id"));assertTrue(created.get("createdAt").getAsString().matches(".*\\.\\d{3}Z"));
        String id=created.get("id").getAsString();assertEquals(0,json(service().list("B","user",null)).get("total").getAsInt());assertEquals(0,json(service().list("admin","admin",null)).get("total").getAsInt());
        failure(404,"NOT_FOUND",()->service().save("B","user",id,input(value,9)));failure(404,"NOT_FOUND",()->service().delete("admin","admin",id,1));
        failure(409,"DUPLICATE_VALUE",()->create("A",value));create("B",value);
        JsonObject updated=json(service().save("A","user",id,input(":))",1)));assertEquals(2,updated.get("revision").getAsInt());failure(409,"REVISION_CONFLICT",()->service().delete("A","user",id,1));service().delete("A","user",id,2);failure(404,"NOT_FOUND",()->service().delete("A","user",id,2));
    }
    @Test void validationGoldenValuesAndBoundaries()throws Exception {
        JsonObject fixture;
        try(var stream=PrivateTest.class.getResourceAsStream("/emotes/fixtures/fixtures.json")) {
            assertNotNull(stream, "Required EmoteUtils golden fixture missing from test classpath");
            fixture=JsonParser.parseString(new String(stream.readAllBytes(),StandardCharsets.UTF_8)).getAsJsonObject();
        }
        for(JsonElement e:fixture.getAsJsonArray("values")){JsonObject v=e.getAsJsonObject();if(v.get("accept").getAsBoolean())assertDoesNotThrow(()->input(v.get("value").getAsString(),0),v.get("id").getAsString());else assertThrows(EmoteService.Failure.class,()->input(v.get("value").getAsString(),0),v.get("id").getAsString());}
        input("\ud83d\ude00".repeat(256),0);failure(422,"INVALID_VALUE",()->input("\ud83d\ude00".repeat(257),0));
        for(String s:List.of("\ud800","\udc00","x\n","x\u202e","x\u2066","x\ufeff","x\ue000","x\ufdd0","x\u0378","\u0301","\u200d","\ufe0f"))assertThrows(EmoteService.Failure.class,()->input(s,0));
        String tag="\ud83c\udff4\udb40\udc67\udb40\udc62\udb40\udc65\udb40\udc6e\udb40\udc67\udb40\udc7f";input(tag+" "+tag,0);failure(422,"INVALID_VALUE",()->input(tag+"\udb40\udc61",0));
    }
    @Test void structuralFieldsAndStrictJson()throws Exception{
        String base="{\"name\":\"ok\",\"value\":\":))\",\"kind\":\"ascii\",\"categoryId\":\"custom\"}";
        for(String s:List.of("[]","null","{\"name\":1,\"name\":2}","{'name':'x'}","{\"name\":NaN}",base+"{}"))assertThrows(EmoteService.Failure.class,()->PrivateValidation.body(new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8))));
        assertThrows(EmoteService.Failure.class,()->PrivateValidation.body(new ByteArrayInputStream(new byte[]{(byte)0xff})));
        for(int size:List.of(16383,16384)){String padded=base+" ".repeat(size-base.length());PrivateValidation.fields(PrivateValidation.body(new ByteArrayInputStream(padded.getBytes(StandardCharsets.UTF_8))),false);}
        var oversized=assertThrows(EmoteService.Failure.class,()->PrivateValidation.body(new ByteArrayInputStream(new byte[16385])));assertEquals(413,oversized.status);
        JsonObject o=JsonParser.parseString(base).getAsJsonObject();for(String field:List.of("owner","ownerId","owner_id")){o.addProperty(field,"B");failure(400,"INVALID_BODY",()->PrivateValidation.fields(o,false));o.remove(field);}
        for(String revision:List.of("0","-1","1.0","1e0","2147483648")){o.add("revision",JsonParser.parseString(revision));failure(400,"INVALID_BODY",()->PrivateValidation.fields(o,true));}o.remove("revision");
        for(int n:List.of(1,80)){o.addProperty("name","\ud83d\ude00".repeat(n));PrivateValidation.fields(o,false);}o.addProperty("name","x".repeat(81));failure(422,"INVALID_FIELD",()->PrivateValidation.fields(o,false));o.addProperty("name","\t name ");failure(422,"INVALID_FIELD",()->PrivateValidation.fields(o,false));
    }
    @Test void tagsAndAsciiKind(){JsonObject o=json(input(":))",0));o.remove("revision");o.addProperty("kind","ascii");o.add("tags",JsonParser.parseString("[\" X Y \",\"x y\",\"É\",\"é\"]"));assertEquals(List.of("x y","É","é"),PrivateValidation.fields(o,false).tags());o.addProperty("value","é");failure(422,"INVALID_VALUE",()->PrivateValidation.fields(o,false));o.addProperty("value",":))");for(int n:List.of(10,11)){JsonArray tags=new JsonArray();for(int i=0;i<n;i++)tags.add("x".repeat(30));o.add("tags",tags);if(n==10)PrivateValidation.fields(o,false);else failure(422,"INVALID_FIELD",()->PrivateValidation.fields(o,false));}}
    @Test void literalSearchPagingAndUnknownQueries(){create("A","x%_\\' <script> literal");create("A","other");assertEquals(1,json(service().list("A","user","q=%25_")).get("total").getAsInt());assertEquals(0,json(service().list("B","user","q=%25_")).get("total").getAsInt());assertEquals(0,json(service().list("A","user","offset=500")).getAsJsonArray("items").size());for(String q:List.of("owner=A","q=x&q=y","q=%ff","limit=101","limit=0","offset=501","offset=-1","limit=1.0","q="+"x".repeat(101)))failure(400,"INVALID_QUERY",()->service().list("A","user",q));}
    List<Integer> race(List<Callable<Integer>> actions)throws Exception{
        var pool=Executors.newFixedThreadPool(actions.size());CountDownLatch ready=new CountDownLatch(actions.size()),go=new CountDownLatch(1);try{List<Future<Integer>> futures=new ArrayList<>();for(var action:actions)futures.add(pool.submit(()->{ready.countDown();assertTrue(go.await(5,TimeUnit.SECONDS));try{return action.call();}catch(EmoteService.Failure e){return e.status;}}));assertTrue(ready.await(5,TimeUnit.SECONDS));go.countDown();List<Integer> statuses=new ArrayList<>();for(var f:futures)statuses.add(f.get(15,TimeUnit.SECONDS));Collections.sort(statuses);return statuses;}finally{pool.shutdownNow();}}
    @Test void synchronizedDuplicateAndRevisionRaces()throws Exception{
        assertEquals(List.of(201,409),race(List.of(()->{create("A","same");return 201;},()->{create("A","same");return 201;})));
        String id=json(service().list("A","user",null)).getAsJsonArray("items").get(0).getAsJsonObject().get("id").getAsString();
        assertEquals(List.of(200,409),race(List.of(()->{service().save("A","user",id,input("updated",1));return 200;},()->{service().save("A","user",id,input("other",1));return 200;})));
        assertEquals(List.of(200,409),race(List.of(()->{service().save("A","user",id,input("final",2));return 200;},()->{service().delete("A","user",id,1);return 200;})));
    }
    @Test void synchronizedQuotaAndRelease()throws Exception{
        for(int i=0;i<499;i++)create("A","fixture-"+i);
        assertEquals(List.of(201,429),race(List.of(()->{create("A","new1");return 201;},()->{create("A","new2");return 201;})));assertEquals(500,json(service().list("A","user",null)).get("total").getAsInt());failure(409,"DUPLICATE_VALUE",()->create("A","fixture-1"));
        JsonObject row=json(service().list("A","user",null)).getAsJsonArray("items").get(0).getAsJsonObject();service().delete("A","user",row.get("id").getAsString(),1);create("A","released");create("B","released");
    }
    @Test void collisionAndRevisionExhaustionFailWithoutMutation()throws Exception{
        String id=create("A","first").get("id").getAsString();try(Connection c=open()){sql(c,"UPDATE emote_user_entry SET value_hash='"+CatalogSeed.sha("different".getBytes(StandardCharsets.UTF_8))+"'");}failure(503,"VALUE_HASH_COLLISION",()->create("A","different"));
        try(Connection c=open()){sql(c,"UPDATE emote_user_entry SET revision=2147483647");}failure(409,"REVISION_EXHAUSTED",()->service().save("A","user",id,input("replace",Integer.MAX_VALUE)));assertEquals("first",json(service().list("A","user",null)).getAsJsonArray("items").get(0).getAsJsonObject().get("value").getAsString());
    }
    @Test void rateConcurrencyAccountIsolationAndRecovery()throws Exception{
        AtomicLong clock=new AtomicLong(1000);PrivateRateLimit limiter=new PrivateRateLimit(clock::get);List<Callable<Integer>> calls=new ArrayList<>();for(int i=0;i<40;i++)calls.add(()->limiter.attempt("A")==0?200:429);List<Integer> statuses=race(calls);assertEquals(30,Collections.frequency(statuses,200));assertEquals(10,Collections.frequency(statuses,429));assertEquals(60,limiter.attempt("A"));assertEquals(0,limiter.attempt("B"));clock.addAndGet(59500);assertEquals(1,limiter.attempt("A"));clock.addAndGet(500);assertEquals(0,limiter.attempt("A"));assertEquals(1,limiter.buckets());
    }
    @Test void databaseUnavailableDisabledRemovedAndGuest(){failure(503,"DB_UNAVAILABLE",()->new PrivateService(()->null).list("A","user",null));failure(403,"GUEST_RESTRICTED",()->service().list("Guest User","user",null));failure(403,"GUEST_RESTRICTED",()->service().save("A","guest",null,input("x",0)));failure(401,"UNAUTHENTICATED",()->service().list("missing","user",null));}
    @Test void completeFieldBoundaries() {
        JsonObject o=json(input("x",0));o.remove("revision");
        for(String key:List.of("name","value","kind","categoryId")){var copy=o.deepCopy();copy.remove(key);failure(400,"INVALID_BODY",()->PrivateValidation.fields(copy,false));copy.add(key,JsonNull.INSTANCE);failure(400,"INVALID_BODY",()->PrivateValidation.fields(copy,false));copy.addProperty(key,42);failure(400,"INVALID_BODY",()->PrivateValidation.fields(copy,false));}
        for(String field:List.of("kind","categoryId")){var copy=o.deepCopy();copy.addProperty(field,"unknown");failure(422,"INVALID_FIELD",()->PrivateValidation.fields(copy,false));}
        for(int length:List.of(0,1,29,30,31)){var copy=o.deepCopy();JsonArray tags=new JsonArray();tags.add("a".repeat(length));copy.add("tags",tags);if(length==0||length==31)failure(422,"INVALID_FIELD",()->PrivateValidation.fields(copy,false));else assertEquals(1,PrivateValidation.fields(copy,false).tags().size());}
        for(JsonElement tags:List.of(JsonNull.INSTANCE,new JsonPrimitive("tag"))){var copy=o.deepCopy();copy.add("tags",tags);failure(400,"INVALID_BODY",()->PrivateValidation.fields(copy,false));}
        for(String q:List.of("limit=1","limit=100","offset=0","offset=500","q="+"a".repeat(100)))assertNotNull(service().list("A","user",q));
        for(String id:List.of("x","ABCDEF00-0000-0000-0000-000000000000","","00000000-0000-0000-0000-00000000000"))failure(400,"INVALID_QUERY",()->service().delete("A","user",id,1));
    }
    @Test void sameRevisionUpdateDeleteRaceAndFullQuota()throws Exception {
        String id=create("A","race").get("id").getAsString();var statuses=race(List.of(()->{service().save("A","user",id,input("edited",1));return 200;},()->{service().delete("A","user",id,1);return 200;}));assertTrue(statuses.equals(List.of(200,409))||statuses.equals(List.of(200,404)),statuses.toString());
        var list=json(service().list("A","user",null));if(list.get("total").getAsInt()==1)assertEquals(2,list.getAsJsonArray("items").get(0).getAsJsonObject().get("revision").getAsInt());
        for(int i=list.get("total").getAsInt();i<500;i++)create("A","full-"+i);
        assertEquals(List.of(429,429),race(List.of(()->{create("A","overflow-one");return 201;},()->{create("A","overflow-two");return 201;})));assertEquals(500,json(service().list("A","user",null)).get("total").getAsInt());
    }
    @Test void privateMigrationPartialFailureAndTamperingRollback()throws Exception {
        try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+dir.resolve("migration.db"))){EmoteMigration.migrate(c);sql(c,"CREATE TABLE emote_private_owner_updated(x)");assertThrows(SQLException.class,()->PrivateMigration.migrate(c));assertEquals(0,count(c,"SELECT count(*) FROM sqlite_master WHERE name='emote_user_entry'"));assertEquals(2,count(c,"SELECT count(*) FROM emote_schema_migration"));sql(c,"DROP TABLE emote_private_owner_updated");PrivateMigration.migrate(c);sql(c,"UPDATE emote_schema_migration SET checksum='"+"a".repeat(64)+"' WHERE migration_id='003-private'");assertThrows(SQLException.class,()->PrivateMigration.migrate(c));}
    }
}
