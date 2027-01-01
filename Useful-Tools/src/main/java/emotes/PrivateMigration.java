package emotes;

import java.sql.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/** Separate additive migration preserves the previously accepted catalog checksums. */
public final class PrivateMigration {
    private PrivateMigration() { }
    public static void migrate(Connection c)throws SQLException {
        EmoteDb.configure(c);
        String sql=new String(CatalogSeed.resource("/emotes/003-private.sql"),StandardCharsets.UTF_8),hash=CatalogSeed.sha(sql.getBytes(StandardCharsets.UTF_8));
        EmoteDb.transaction(c,true,()->{
            EmoteMigration.verifyInstalled(c);
            if(!EmoteMigration.applied(c,"003-private",hash)) {
                for(String part:sql.split("-- statement"))try(Statement s=c.createStatement()){s.execute(part);}
                try(PreparedStatement p=c.prepareStatement("INSERT INTO emote_schema_migration VALUES('003-private',?,?)")){p.setString(1,hash);p.setString(2,Instant.now().toString());p.executeUpdate();}
            }
            for(String part:sql.split("-- statement")) {
                String expected=part.trim().replaceFirst(";$","");var m=java.util.regex.Pattern.compile("CREATE (?:TABLE|INDEX) ([a-z_]+)").matcher(expected);if(!m.find())throw new SQLException("Invalid private migration");
                try(PreparedStatement p=c.prepareStatement("SELECT sql FROM sqlite_master WHERE name=?")){p.setString(1,m.group(1));try(ResultSet rs=p.executeQuery()){if(!rs.next()||!expected.equals(rs.getString(1)))throw new SQLException("Private schema mismatch");}}
            }
            try(Statement s=c.createStatement();ResultSet rs=s.executeQuery("PRAGMA foreign_key_check")){if(rs.next())throw new SQLException("Private foreign key failure");}
            return null;
        });
    }
}
