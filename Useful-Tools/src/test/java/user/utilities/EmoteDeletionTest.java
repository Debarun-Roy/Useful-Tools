package user.utilities;

import emotes.*;
import java.sql.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class EmoteDeletionTest {
    @TempDir Path dir;
    Connection open()throws SQLException{return DriverManager.getConnection("jdbc:sqlite:"+dir.resolve("delete.db"));}
    void sql(Connection c,String sql)throws SQLException{try(Statement s=c.createStatement()){s.execute(sql);}}
    long count(Connection c,String table)throws SQLException{try(Statement s=c.createStatement();ResultSet rs=s.executeQuery("SELECT count(*) FROM "+table)){rs.next();return rs.getLong(1);}}
    PrivateService service(){return new PrivateService(this::open);}
    void create(String owner,String value){service().save(owner,"user",null,new PrivateValidation.Input("Fixture",value,"ascii","custom",List.of(),0));}
    @BeforeEach void setup()throws Exception{try(Connection c=open()){EmoteMigration.migrate(c);PrivateMigration.migrate(c);CatalogImport.install(c);sql(c,"INSERT INTO user_table(username,hashed_password) VALUES('A','fixture'),('B','fixture')");sql(c,"UPDATE tool_toggles SET enabled=1 WHERE tool_path='/emote-utils'");}create("A","first");create("B","other");}
    @Test void disabledDataDeletionRepeatAndRemovalPreserveOtherOwnerAndCatalog()throws Exception{try(Connection c=open()){sql(c,"UPDATE tool_toggles SET enabled=0");UserUtils.deleteAtomically(c,"A",false);UserUtils.deleteAtomically(c,"A",false);assertEquals(1,count(c,"emote_user_entry"));assertEquals(2,count(c,"user_table"));assertEquals(5369,count(c,"emote_catalog_entry"));UserUtils.deleteAtomically(c,"A",true);assertEquals(1,count(c,"user_table"));assertEquals(1,count(c,"emote_user_entry"));}}
    @Test void cleanupFailureRollsBackPrivateAndAccountRows()throws Exception{try(Connection c=open()){sql(c,"CREATE TRIGGER block_delete BEFORE DELETE ON user_table BEGIN SELECT RAISE(ABORT,'fixture'); END");assertThrows(SQLException.class,()->UserUtils.deleteAtomically(c,"A",true));assertEquals(2,count(c,"emote_user_entry"));assertEquals(2,count(c,"user_table"));sql(c,"DROP TRIGGER block_delete");sql(c,"CREATE TRIGGER block_private BEFORE DELETE ON emote_user_entry BEGIN SELECT RAISE(ABORT,'fixture'); END");assertThrows(SQLException.class,()->UserUtils.deleteAtomically(c,"A",false));assertEquals(2,count(c,"emote_user_entry"));}}
    @Test void independentMutationRemovalRaceNeverLeavesOrphans()throws Exception{
        var pool=Executors.newFixedThreadPool(2);var ready=new CountDownLatch(2);var go=new CountDownLatch(1);
        try{
            Future<Boolean> removal=pool.submit(()->{ready.countDown();go.await();try(Connection c=open()){UserUtils.deleteAtomically(c,"A",true);return true;}catch(SQLException e){return false;}});
            Future<Integer> mutation=pool.submit(()->{ready.countDown();go.await();try{create("A","racing");return 201;}catch(EmoteService.Failure e){return e.status;}});
            assertTrue(ready.await(5,TimeUnit.SECONDS));go.countDown();boolean removed=removal.get(10,TimeUnit.SECONDS);assertTrue(Set.of(201,401,503).contains(mutation.get(10,TimeUnit.SECONDS)));
            try(Connection c=open()){if(!removed)UserUtils.deleteAtomically(c,"A",true);assertEquals(1,count(c,"emote_user_entry"));EmoteDb.configure(c);try(Statement s=c.createStatement();ResultSet rs=s.executeQuery("PRAGMA foreign_key_check")){assertFalse(rs.next());}}
            assertThrows(EmoteService.Failure.class,()->create("A","late"));
        }finally{pool.shutdownNow();}
    }
    @Test void repeatedImportAndRetainedActivationLeavePrivateBytesIntact()throws Exception{try(Connection c=open()){String before;try(Statement s=c.createStatement();ResultSet rs=s.executeQuery("SELECT group_concat(owner_id||':'||value||':'||revision,'|') FROM emote_user_entry ORDER BY id")){rs.next();before=rs.getString(1);}CatalogImport.install(c);CatalogImport.activate(c,CatalogSeed.VERSION);PrivateMigration.migrate(c);try(Statement s=c.createStatement();ResultSet rs=s.executeQuery("SELECT group_concat(owner_id||':'||value||':'||revision,'|') FROM emote_user_entry ORDER BY id")){rs.next();assertEquals(before,rs.getString(1));}}}
}
