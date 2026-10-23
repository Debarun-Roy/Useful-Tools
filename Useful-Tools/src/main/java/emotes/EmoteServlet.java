package emotes;

import java.io.IOException;
import jakarta.servlet.http.*;
import common.ApiResponse;
import com.google.gson.Gson;

public final class EmoteServlet extends HttpServlet {
    @Override protected void service(HttpServletRequest req,HttpServletResponse res) throws IOException {
        String privatePath=req.getPathInfo();
        if(privatePath!=null&&(privatePath.equals("/mine")||privatePath.startsWith("/mine/"))) { privateRequest(req,res,privatePath);return; }
        if(!"GET".equals(req.getMethod())) {res.setHeader("Allow","GET");EmoteFilter.fail(res,405,"METHOD_NOT_ALLOWED");return;}
        String path=req.getPathInfo();
        if(!"/categories".equals(path) && !"/catalog".equals(path)){EmoteFilter.fail(res,404,"NOT_FOUND");return;}
        try {
            Object data=new EmoteService().read((String)req.getAttribute("username"),(String)req.getAttribute("role"),req.getQueryString(),"/categories".equals(path));
            res.getWriter().print(new Gson().toJson(ApiResponse.ok(data)));
        }catch(EmoteService.Failure e){EmoteFilter.fail(res,e.status,e.code);}
    }
    private void privateRequest(HttpServletRequest req,HttpServletResponse res,String path)throws IOException {
        String method=req.getMethod(),owner=(String)req.getAttribute("username"),role=(String)req.getAttribute("role");
        boolean collection=path.equals("/mine");String allow=collection?"GET, POST":"PUT, DELETE";
        try {
            if(!(collection?java.util.Set.of("GET","POST"):java.util.Set.of("PUT","DELETE")).contains(method)){res.setHeader("Allow",allow);throw PrivateValidation.fail(405,"METHOD_NOT_ALLOWED");}
            PrivateService service=new PrivateService();Object data;
            if(method.equals("GET"))data=service.list(owner,role,req.getQueryString());
            else {
                int retry=PrivateRateLimit.INSTANCE.attempt(owner);if(retry>0){res.setHeader("Retry-After",String.valueOf(retry));throw PrivateValidation.fail(429,"RATE_LIMITED");}
                if(method.equals("DELETE")){
                    // Bounded read also rejects unknown/chunked bodies rather than ignoring them.
                    byte[] bytes=req.getInputStream().readNBytes(16385);
                    if(bytes.length>16384)throw PrivateValidation.fail(413,"BODY_TOO_LARGE");
                    if(bytes.length>0)throw PrivateValidation.fail(400,"INVALID_BODY");
                    var q=PrivateService.query(req.getQueryString(),java.util.Set.of("revision"));
                    data=service.delete(owner,role,PrivateService.id(path.substring(6)),PrivateValidation.number(q.getOrDefault("revision",""),1,Integer.MAX_VALUE,"INVALID_QUERY"));
                } else {
                    String encoding=req.getHeader("Content-Encoding");if(encoding!=null&&!encoding.equalsIgnoreCase("identity"))throw PrivateValidation.fail(400,"INVALID_BODY");
                    // Read bounded bytes before content-type validation to preserve body-limit precedence.
                    byte[] bytes=req.getInputStream().readNBytes(16385);if(bytes.length>16384)throw PrivateValidation.fail(413,"BODY_TOO_LARGE");
                    String type=req.getContentType();if(type==null||!type.split(";",2)[0].trim().equalsIgnoreCase("application/json"))throw PrivateValidation.fail(400,"INVALID_CONTENT_TYPE");
                    var body=PrivateValidation.body(new java.io.ByteArrayInputStream(bytes));
                    PrivateService.query(req.getQueryString(),java.util.Set.of());
                    String target=collection?null:PrivateService.id(path.substring(6));
                    data=service.save(owner,role,target,PrivateValidation.fields(body,!collection));
                    if(collection)res.setStatus(201);
                }
            }
            res.getWriter().print(new Gson().toJson(ApiResponse.ok(data)));
        }catch(EmoteService.Failure e){if(e.code.equals("QUOTA_EXCEEDED"))res.setHeader("Retry-After","60");EmoteFilter.fail(res,e.status,e.code);}
    }
}
