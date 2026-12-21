package vn.doancnpm.common.web;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** Bound chunked as well as Content-Length bodies before JSON decoding. Never log request bytes. */
public class BoundedJsonBodyFilter extends OncePerRequestFilter {
    private final String prefix;
    private final int maxBytes;
    private final String tooLargeCode;
    public BoundedJsonBodyFilter(String prefix,int maxBytes) {this(prefix,maxBytes,"PAYLOAD_TOO_LARGE");}
    public BoundedJsonBodyFilter(String prefix,int maxBytes,String tooLargeCode) {
        if(tooLargeCode==null||!java.util.Set.of("PAYLOAD_TOO_LARGE","C2_BODY_TOO_LARGE").contains(tooLargeCode))throw new IllegalArgumentException("Invalid body limit code");
        this.prefix=prefix;this.maxBytes=maxBytes;this.tooLargeCode=tooLargeCode;
    }
    @Override protected String getAlreadyFilteredAttributeName() {
        // Different approved URI prefixes must not suppress each other's body limits.
        return getClass().getName()+":"+prefix+":"+maxBytes+ALREADY_FILTERED_SUFFIX;
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws ServletException,IOException {
        // Match the decoded application path used for routing, not an encoded wire URI.
        String path=request.getServletPath();
        if(path.isEmpty()) path=org.springframework.web.util.UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        else if(request.getPathInfo()!=null) path+=request.getPathInfo();
        if(!path.startsWith(prefix)||request.getMethod().equals("GET")) {chain.doFilter(request,response);return;}
        byte[] body=request.getInputStream().readNBytes(maxBytes+1);
        if(body.length>maxBytes) {reject(response,413,tooLargeCode);return;}
        chain.doFilter(new HttpServletRequestWrapper(request) {
            @Override public ServletInputStream getInputStream() {
                var input=new ByteArrayInputStream(body);
                return new ServletInputStream() {
                    @Override public int read() {return input.read();}
                    @Override public boolean isFinished() {return input.available()==0;}
                    @Override public boolean isReady() {return true;}
                    @Override public void setReadListener(ReadListener listener) {throw new UnsupportedOperationException("Synchronous JSON requests only");}
                };
            }
            @Override public BufferedReader getReader() {return new BufferedReader(new InputStreamReader(getInputStream(),StandardCharsets.UTF_8));}
        },response);
    }
    private void reject(HttpServletResponse response,int status,String code) throws IOException {
        response.setStatus(status);response.setContentType("application/json");response.setHeader("Cache-Control","no-store");
        response.getWriter().write("{\"code\":\""+code+"\"}");
    }
}
