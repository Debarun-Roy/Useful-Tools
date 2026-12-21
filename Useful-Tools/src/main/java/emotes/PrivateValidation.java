package emotes;

import com.google.gson.*;
import com.google.gson.stream.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;

/** User input only; authoritative catalog imports have a separate exact-source policy. */
public final class PrivateValidation {
    public static final Set<String> KINDS=Set.of("ascii","kaomoji","symbol","emoji");
    public static final Set<String> CATEGORIES=Set.of("happy","wink","playful","sad","surprised","neutral","confused","angry","cool","affection","sleepy","embarrassed","actions","animals","hearts","stars","arrows","math","music","marks","shapes","decorative","custom");
    private static final JsonObject POLICY=policy();
    private static JsonObject policy() {
        try { return JsonParser.parseString(new String(CatalogSeed.resource("/emotes/unicode17.json"),StandardCharsets.UTF_8)).getAsJsonObject(); }
        catch(Exception e){throw new ExceptionInInitializerError(e);}
    }
    static EmoteService.Failure fail(int status,String code){return new EmoteService.Failure(status,code);}
    static int flags(int cp) {
        JsonArray ranges=POLICY.getAsJsonArray("ranges");int low=0,high=ranges.size()-1;
        while(low<=high){int mid=(low+high)>>>1;JsonArray r=ranges.get(mid).getAsJsonArray();if(cp<r.get(0).getAsInt())high=mid-1;else if(cp>r.get(1).getAsInt())low=mid+1;else return r.get(2).getAsInt();}return 0;
    }
    public static void text(String s,boolean value) {
        int[] cps=s.codePoints().toArray();boolean visible=false;
        for(int cp:cps) {
            int f=flags(cp);boolean exception=value&&(cp==0x200d||cp>=0xfe00&&cp<=0xfe0f||cp>=0xe0100&&cp<=0xe01ef||cp>=0xe0020&&cp<=0xe007f);
            if((f&1)!=0 || (f&2)!=0&&!exception)throw fail(422,value?"INVALID_VALUE":"INVALID_FIELD");
            if((f&14)==0&&!exception)visible=true;
        }
        if(!visible)throw fail(422,value?"INVALID_VALUE":"INVALID_FIELD");
        if(value) for(int i=0;i<cps.length;i++) if(cps[i]>=0xe0000&&cps[i]<=0xe007f) {
            int start=i;while(i+1<cps.length&&cps[i+1]>=0xe0000&&cps[i+1]<=0xe007f)i++;
            String sequence=start==0?"":new String(cps,start-1,i-start+2);boolean recognized=false;
            for(JsonElement e:POLICY.getAsJsonArray("tagSequences"))if(e.getAsString().equals(sequence))recognized=true;
            if(!recognized)throw fail(422,"INVALID_VALUE");
        }
    }
    static String trim(String s){int a=0,b=s.length();while(a<b&&(flags(s.codePointAt(a))&8)!=0)a+=Character.charCount(s.codePointAt(a));while(b>a&&(flags(s.codePointBefore(b))&8)!=0)b-=Character.charCount(s.codePointBefore(b));return s.substring(a,b);}
    static String string(JsonObject o,String key){JsonElement v=o.get(key);if(v==null||!v.isJsonPrimitive()||!v.getAsJsonPrimitive().isString())throw fail(400,"INVALID_BODY");return v.getAsString();}
    public record Input(String name,String value,String kind,String categoryId,List<String> tags,int revision) { }
    public static Input fields(JsonObject o,boolean update) {
        Set<String> allowed=update?Set.of("name","value","kind","categoryId","tags","revision"):Set.of("name","value","kind","categoryId","tags");
        if(!allowed.containsAll(o.keySet()))throw fail(400,"INVALID_BODY");
        String name=string(o,"name"),value=string(o,"value"),kind=string(o,"kind"),category=string(o,"categoryId");
        // Validate controls before name-only edge trimming.
        text(name,false);name=trim(name);text(value,true);
        if(name.codePointCount(0,name.length())>80||!KINDS.contains(kind)||!CATEGORIES.contains(category))throw fail(422,"INVALID_FIELD");
        if(value.codePointCount(0,value.length())>256||value.getBytes(StandardCharsets.UTF_8).length>2048||kind.equals("ascii")&&value.codePoints().anyMatch(cp->cp>127))throw fail(422,"INVALID_VALUE");
        LinkedHashSet<String> tags=new LinkedHashSet<>();
        if(o.has("tags")) {
            if(!o.get("tags").isJsonArray())throw fail(400,"INVALID_BODY");JsonArray a=o.getAsJsonArray("tags");if(a.size()>10)throw fail(422,"INVALID_FIELD");
            for(JsonElement e:a){if(!e.isJsonPrimitive()||!e.getAsJsonPrimitive().isString())throw fail(400,"INVALID_BODY");String tag=e.getAsString();text(tag,false);tag=trim(tag);if(tag.codePointCount(0,tag.length())>30)throw fail(422,"INVALID_FIELD");StringBuilder b=new StringBuilder();tag.codePoints().forEach(cp->b.appendCodePoint(cp>=65&&cp<=90?cp+32:cp));tags.add(b.toString());}
        }
        int revision=0;if(update){JsonElement v=o.get("revision");if(v==null||!v.isJsonPrimitive()||!v.getAsJsonPrimitive().isNumber())throw fail(400,"INVALID_BODY");revision=number(v.getAsString(),1,Integer.MAX_VALUE,"INVALID_BODY");}
        return new Input(name,value,kind,category,List.copyOf(tags),revision);
    }
    static int number(String s,int min,int max,String code){try{if(!s.matches("[0-9]+"))throw new NumberFormatException();int n=Integer.parseInt(s);if(n<min||n>max)throw new NumberFormatException();return n;}catch(NumberFormatException e){throw fail(400,code);}}
    /** Strict streamed JSON; detect duplicate keys before a JSON object can discard them. */
    public static JsonObject body(InputStream in) throws IOException {
        byte[] bytes=in.readNBytes(16385);if(bytes.length>16384)throw fail(413,"BODY_TOO_LARGE");
        try {
            String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            JsonReader reader=new JsonReader(new StringReader(text));reader.setLenient(false);
            JsonElement result=read(reader,0);if(!result.isJsonObject()||reader.peek()!=JsonToken.END_DOCUMENT)throw fail(400,"INVALID_BODY");return result.getAsJsonObject();
        }catch(CharacterCodingException|IllegalStateException e){throw fail(400,"INVALID_BODY");}
        catch(IOException|NumberFormatException e){throw fail(400,"INVALID_BODY");}
    }
    private static JsonElement read(JsonReader r,int depth)throws IOException {
        if(depth>4)throw fail(400,"INVALID_BODY");
        return switch(r.peek()) {
            case BEGIN_OBJECT -> {JsonObject o=new JsonObject();r.beginObject();while(r.hasNext()){String k=r.nextName();if(o.has(k))throw fail(400,"INVALID_BODY");o.add(k,read(r,depth+1));}r.endObject();yield o;}
            case BEGIN_ARRAY -> {JsonArray a=new JsonArray();r.beginArray();while(r.hasNext())a.add(read(r,depth+1));r.endArray();yield a;}
            case STRING -> new JsonPrimitive(r.nextString());
            case NUMBER -> new JsonPrimitive(new com.google.gson.internal.LazilyParsedNumber(r.nextString()));
            case BOOLEAN -> new JsonPrimitive(r.nextBoolean());
            case NULL -> {r.nextNull();yield JsonNull.INSTANCE;}
            default -> throw fail(400,"INVALID_BODY");
        };
    }
}
