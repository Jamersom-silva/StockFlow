package com.stockflow.shared.infrastructure.security;

import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.infrastructure.security.AuthRateLimiter;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;

/**
 * Atribui requestId local, bloqueia API Keys ainda não implementadas e limita
 * corpos JSON/tentativas de autenticação antes do controller.
 */
final class RequestSecurityFilter extends OncePerRequestFilter {
    static final String REQUEST_ID="stockflow.requestId";
    private static final int MAX_BODY=16*1024;
    private static final int CATALOG_BODY=64*1024;
    private static final Set<String> PUBLIC_AUTH=Set.of("/api/v1/auth/login","/api/v1/auth/refresh",
            "/api/v1/auth/logout","/api/v1/auth/invitations/accept");
    private final AuthRateLimiter limiter;
    RequestSecurityFilter(AuthRateLimiter limiter) { this.limiter=limiter; }

    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException,IOException {
        String id=UUID.randomUUID().toString();
        request.setAttribute(REQUEST_ID,id);
        response.setHeader("X-Request-Id",id);

        // Não confiar no X-Forwarded-For arbitrário: limite baseado no peer observado.
        String path=request.getRequestURI().substring(request.getContextPath().length());
        if(request.getHeader("X-API-Key")!=null) {
            SecurityProblems.write(request,response,401,"INVALID_CREDENTIALS","Credenciais inválidas ou expiradas.");
            return;
        }
        try {
            if("POST".equals(request.getMethod()) && PUBLIC_AUTH.contains(path)) {
                limiter.check("ip:"+request.getRemoteAddr(),60);
            }
            boolean catalog=path.matches("/api/v1/(products|variants|categories|suppliers)(/.*)?");
            boolean inventory=path.matches("/api/v1/(locations|batches|movements)(/.*)?") ||
                    path.matches("/api/v1/variants/[^/]+/minimum-stock/[^/]+");
            boolean expiration=path.equals("/api/v1/inspections") || path.matches("/api/v1/alerts/[^/]+/acknowledgement") || path.matches("/api/v1/products/[^/]+/expiration-policy");
            int bodyLimit=(catalog || inventory) && !expiration?CATALOG_BODY:MAX_BODY;
            if(("POST".equals(request.getMethod()) || "PATCH".equals(request.getMethod()) || (inventory || expiration) && "PUT".equals(request.getMethod())) &&
                    (inventory || catalog || expiration || PUBLIC_AUTH.contains(path) || path.equals("/api/v1/company") || path.startsWith("/api/v1/memberships"))) {
                if(request.getContentLengthLong()>bodyLimit) {
                    SecurityProblems.write(request,response,413,"PAYLOAD_TOO_LARGE","Corpo da requisição excede o limite.");
                    return;
                }
                // Também limita corpos chunked: lê no máximo o limite + 1 byte.
                byte[] bytes=request.getInputStream().readNBytes(bodyLimit+1);
                if(bytes.length>bodyLimit) {
                    SecurityProblems.write(request,response,413,"PAYLOAD_TOO_LARGE","Corpo da requisição excede o limite.");
                    return;
                }
                chain.doFilter(new BufferedRequest(request,bytes),response);
                return;
            }
            chain.doFilter(request,response);
        } catch(IdentityFailure e) {
            SecurityProblems.write(request,response,e.status(),e.code(),e.getMessage());
        }
    }

    private static final class BufferedRequest extends HttpServletRequestWrapper {
        private final byte[] bytes;
        BufferedRequest(HttpServletRequest request,byte[] bytes){super(request);this.bytes=bytes;}
        @Override public ServletInputStream getInputStream() {
            var in=new ByteArrayInputStream(bytes);
            return new ServletInputStream() {
                @Override public boolean isFinished(){return in.available()==0;}
                @Override public boolean isReady(){return true;}
                @Override public void setReadListener(ReadListener listener){throw new UnsupportedOperationException("Synchronous request only");}
                @Override public int read(){return in.read();}
                @Override public int read(byte[] b,int off,int len){return in.read(b,off,len);}
            };
        }
        @Override public BufferedReader getReader(){return new BufferedReader(new InputStreamReader(getInputStream(),StandardCharsets.UTF_8));}
    }
}
