package emotes;

import com.google.gson.*;
import java.sql.SQLException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;

/** Validates retained byte provenance and independently reconstructs ordered Unicode rows. */
public final class CatalogSeed {
    public static final String VERSION="emote-1-unicode-17.0";
    /** SHA-256 of manifest.json with LF line endings. */
    static final String MANIFEST="d2019fe8fd45d479ade044969b04a664d0804f6a2a582dfc3e56ce62c4906324";
    /**
     * Databases seeded before hashes were line-ending independent recorded the
     * hash of a CRLF copy of the same manifest. The catalog content is identical,
     * so those databases stay valid.
     */
    private static final String LEGACY_CRLF_MANIFEST="e88ec5396124d15663c7314b78802b99f8b832aed6df0a9e11b11b420faa3661";
    public record Entry(String id,String value,String name,String kind,String categoryId,String subgroup,
                        String qualification,String emojiVersion,List<String> codepoints,int sortOrder,List<String> tags) { }
    @FunctionalInterface interface Resources { byte[] read(String name) throws SQLException; }
    private final List<Entry> entries;
    private CatalogSeed(List<Entry> entries) { this.entries=List.copyOf(entries); }
    public List<Entry> entries() { return entries; }
    static boolean isPinnedManifest(String hash) { return MANIFEST.equals(hash) || LEGACY_CRLF_MANIFEST.equals(hash); }
    public static CatalogSeed load() throws SQLException { return load(n -> resource("/emotes/catalog/"+n)); }
    static CatalogSeed load(Resources resources) throws SQLException {
        try {
            byte[] manifest=lf(resources.read("manifest.json"));
            String manifestHash=sha(manifest);
            if(!manifestHash.equals(MANIFEST)) {
                throw new SQLException("Catalog manifest SHA-256 mismatch: expected="+MANIFEST+", actual="+manifestHash);
            }
            JsonObject m;
            try {
                m=JsonParser.parseString(new String(manifest,StandardCharsets.UTF_8)).getAsJsonObject();
            } catch(RuntimeException e) {
                throw new IllegalArgumentException("Invalid JSON in manifest.json: "+safeMessage(e));
            }
            require(m.has("catalogVersion") && VERSION.equals(m.get("catalogVersion").getAsString()),
                    "Catalog manifest version mismatch: expected="+VERSION);
            Map<String,byte[]> bytes=new HashMap<>();
            for(var d:m.getAsJsonObject("sha256").entrySet()) {
                byte[] b=lf(resources.read(d.getKey()));
                String actual=sha(b);
                if(!actual.equals(d.getValue().getAsString())) {
                    throw new SQLException("Catalog resource SHA-256 mismatch: "+d.getKey()
                            +", expected="+d.getValue().getAsString()+", actual="+actual);
                }
                bytes.put(d.getKey(),b);
            }
            require(bytes.size()==4 && bytes.containsKey("sources/UNICODE-LICENSE.txt")
                    && bytes.get("sources/UNICODE-LICENSE.txt").length>0,
                    "Missing or empty required catalog resource: sources/UNICODE-LICENSE.txt");
            List<Entry> unicode=parse(bytes.get("emoji-17.0.json"),"emoji-17.0.json");
            List<Entry> expected=new ArrayList<>();String group=null,subgroup=null;
            Pattern row=Pattern.compile("^([0-9A-F ]+)\\s*;\\s*([a-z-]+)\\s*#\\s*(\\S+) E([0-9.]+) (.+)$");
            for(String line:new String(bytes.get("sources/emoji-test-17.0.txt"),StandardCharsets.UTF_8).split("\\R")) {
                if(line.startsWith("# group: ")) {group=line.substring(9);subgroup=null;}
                else if(line.startsWith("# subgroup: ")) subgroup=line.substring(12);
                else if(!line.isBlank() && !line.startsWith("#")) {
                    Matcher match=row.matcher(line);
                    require(match.matches() && group!=null && subgroup!=null,
                            "Emoji source cross-validation failure: malformed or orphaned row");
                    List<String> points=List.of(match.group(1).trim().split(" +"));String value=decode(points);
                    require(value.equals(match.group(3)),
                            "Emoji/source cross-validation failure: reconstructed value differs for "+match.group(1));
                    expected.add(new Entry("emoji-"+String.join("-",points).toLowerCase(Locale.ROOT),value,match.group(5),"emoji",group,subgroup,match.group(2),match.group(4),points,expected.size(),List.of()));
                }
            }
            require(unicode.size()==5225,
                    "Incorrect Unicode entry count: expected=5225, actual="+unicode.size());
            require(unicode.equals(expected),
                    "Emoji/source cross-validation failure: ordered Unicode reconstruction mismatch");
            List<Entry> curated=parse(bytes.get("text-and-symbols.json"),"text-and-symbols.json");
            require(curated.size()==144,
                    "Curated-entry count mismatch: expected=144, actual="+curated.size());
            List<Entry> all=new ArrayList<>(unicode);all.addAll(curated);Set<String> ids=new HashSet<>();Set<String> curatedValues=new HashSet<>();
            Map<String,Integer> counts=new HashMap<>();
            for(Entry e:all) {
                require(ids.add(e.id), "Duplicate or invalid entry id: "+e.id);
                require(!e.name.isBlank() && !e.categoryId.isBlank(),
                        "Invalid category or sort metadata: blank name/category for "+e.id);
                require(e.sortOrder>=0,
                        "Invalid sort metadata: negative sortOrder for "+e.id);
                require(decode(e.codepoints).equals(e.value),
                        "Incorrect Unicode entry reconstruction for "+e.id);
                require(Set.of("emoji","ascii","kaomoji","symbol").contains(e.kind),
                        "Invalid entry kind for "+e.id+": "+e.kind);
                if(e.kind.equals("emoji")) require(Set.of("fully-qualified","component","minimally-qualified","unqualified").contains(e.qualification),
                        "Invalid emoji qualification for "+e.id+": "+e.qualification);
                else require(e.subgroup==null && e.qualification==null && e.emojiVersion==null && curatedValues.add(e.value),
                        "Invalid curated entry metadata for "+e.id);
                if(e.kind.equals("ascii")) require(e.value.codePoints().allMatch(cp->cp<=127),
                        "Invalid ASCII codepoint for "+e.id);
                counts.merge(e.kind.equals("emoji")?e.qualification:e.kind,1,Integer::sum);
            }
            require(counts.equals(Map.of("fully-qualified",3944,"component",9,"minimally-qualified",1029,"unqualified",243,"ascii",38,"kaomoji",53,"symbol",53)),
                    "Qualification/count mismatch: actual="+counts);
            return new CatalogSeed(all);
        } catch(RuntimeException e) {
            throw new SQLException("Pinned catalog validation failed: " + safeMessage(e), e);
        }
    }
    private static List<Entry> parse(byte[] bytes,String resourceName) {
        List<Entry> result=new ArrayList<>();
        try {
            for(JsonElement element:JsonParser.parseString(new String(bytes,StandardCharsets.UTF_8)).getAsJsonArray()) {
                JsonObject o=element.getAsJsonObject(); List<String> cps=new ArrayList<>(), tags=new ArrayList<>();
                o.getAsJsonArray("codepoints").forEach(v->cps.add(v.getAsString()));
                if(o.has("tags")) o.getAsJsonArray("tags").forEach(v->tags.add(v.getAsString()));
                result.add(new Entry(str(o,"id"),str(o,"value"),str(o,"name"),str(o,"kind"),str(o,"category"),str(o,"subgroup"),str(o,"qualification"),str(o,"emojiVersion"),List.copyOf(cps),o.get("sortOrder").getAsInt(),List.copyOf(tags)));
            }
        } catch(RuntimeException e) {
            throw new IllegalArgumentException("Invalid JSON in "+resourceName+": "+safeMessage(e));
        }
        return result;
    }
    private static String str(JsonObject o,String k) { return o.has(k)?o.get(k).getAsString():null; }
    private static String decode(List<String> points) {
        StringBuilder b=new StringBuilder();for(String hex:points) {
            require(hex.matches("[0-9A-F]{4,6}"), "Invalid codepoint format: "+hex);
            int cp=Integer.parseInt(hex,16);
            require(cp<=0x10ffff && !(cp>=0xd800 && cp<=0xdfff),
                    "Invalid codepoint: "+hex);b.appendCodePoint(cp);
        }return b.toString();
    }
    private static void require(boolean value) { if(!value) throw new IllegalArgumentException("Invalid pinned catalog"); }
    private static void require(boolean value,String detail) { if(!value) throw new IllegalArgumentException(detail); }
    static byte[] resource(String name) throws SQLException {
        String classpathName=name.startsWith("/") ? name.substring(1) : name;
        try {
            try(var in=CatalogSeed.class.getClassLoader().getResourceAsStream(classpathName)) {
                if(in!=null) return in.readAllBytes();
            }
            try(var in=CatalogSeed.class.getResourceAsStream(name)) {
                if(in!=null) return in.readAllBytes();
            }
            throw new SQLException("Required packaged resource missing: " + name);
        } catch(java.io.IOException e) {
            throw new SQLException("Packaged resource unreadable: " + name, e);
        }
    }
    private static String safeMessage(RuntimeException e) {
        String message=e.getMessage();
        return message==null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }
    /** Git may check text out with CRLF on Windows; pinned hashes always cover the LF form. */
    private static byte[] lf(byte[] b) {
        return new String(b,StandardCharsets.ISO_8859_1).replace("\r\n","\n").getBytes(StandardCharsets.ISO_8859_1);
    }
    static String sha(byte[] b) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
}
