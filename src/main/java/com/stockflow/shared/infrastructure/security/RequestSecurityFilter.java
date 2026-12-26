package com.stockflow.shared.infrastructure.security;

import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.infrastructure.security.AuthRateLimiter;
import com.stockflow.integration.application.ApiKeyService;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;
import org.springframework.web.servlet.HandlerMapping;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.Collections;
import java.util.UUID;

/**
 * Atribui requestId local, autentica API Keys de forma independente do JWT e limita
 * corpos JSON/tentativas de autenticação antes do controller.
 */
final class RequestSecurityFilter extends OncePerRequestFilter {
    private static final Logger LOG=LoggerFactory.getLogger(RequestSecurityFilter.class);
    static final String REQUEST_ID="stockflow.requestId";
    private static final int MAX_BODY=16*1024;
    private static final int CATALOG_BODY=64*1024;
    private static final Set<String> PUBLIC_AUTH=Set.of("/api/v1/auth/login","/api/v1/auth/refresh",
            "/api/v1/auth/logout","/api/v1/auth/invitations/accept");
    private final AuthRateLimiter limiter;
    private final ApiKeyService keys;
    private final boolean uiEnabled;
    private final String uiOrigin;
    RequestSecurityFilter(AuthRateLimiter limiter,ApiKeyService keys,boolean uiEnabled,String uiOrigin) {
        this.limiter=limiter;this.keys=keys;this.uiEnabled=uiEnabled;this.uiOrigin=uiOrigin;
    }

    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException,IOException {
        long started=System.nanoTime();
        String id=UUID.randomUUID().toString();
        request.setAttribute(REQUEST_ID,id);
        response.setHeader("X-Request-Id",id);

        // Não confiar no X-Forwarded-For arbitrário: limite baseado no peer observado.
        // Usa o mesmo caminho decodificado do MVC: %69 não contorna guardas por rota.
        String path=UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        try {
            boolean uiSession=uiEnabled&&BrowserUiSecurity.SESSION.contains(path);
            if(uiEnabled&&(BrowserUiSecurity.ASSETS.contains(path)||uiSession))BrowserUiSecurity.headers(response);
            if(uiSession)BrowserUiSecurity.guard(request,uiOrigin);
            // Rejeitar ambiguidade de autenticação, inclusive múltiplos cabeçalhos.
            var headers=Collections.list(request.getHeaders("X-API-Key"));
            if(!headers.isEmpty()) {
                if(headers.size()!=1 || request.getHeader("Authorization")!=null)throw IdentityFailure.invalidCredential();
                var principal=keys.authenticate(headers.getFirst(),request.getRemoteAddr());
                var context=SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,
                        principal.scopes().stream().map(s->new SimpleGrantedAuthority("SCOPE_"+s)).toList()));
                SecurityContextHolder.setContext(context);
            }
            if("POST".equals(request.getMethod()) && (PUBLIC_AUTH.contains(path)||uiSession)) {
                limiter.check("ip:"+request.getRemoteAddr(),60);
            }
            boolean catalog=path.matches("/api/v1/(products|variants|categories|suppliers)(/.*)?");
            boolean inventory=path.matches("/api/v1/(locations|batches|movements)(/.*)?") ||
                    path.matches("/api/v1/variants/[^/]+/minimum-stock/[^/]+");
            boolean expiration=path.equals("/api/v1/inspections") || path.matches("/api/v1/alerts/[^/]+/acknowledgement") || path.matches("/api/v1/products/[^/]+/expiration-policy");
            boolean integration=path.equals("/api/v1/integrations/sales") || path.matches("/api/v1/api-keys(/.*)?");
            int bodyLimit=(catalog || inventory || integration) && !expiration?CATALOG_BODY:MAX_BODY;
            if(("POST".equals(request.getMethod()) || "PATCH".equals(request.getMethod()) || (inventory || expiration) && "PUT".equals(request.getMethod())) &&
                    (inventory || catalog || expiration || integration || uiSession || PUBLIC_AUTH.contains(path) || path.equals("/api/v1/company") || path.startsWith("/api/v1/memberships"))) {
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
        } finally {
            // Sinais operacionais sem query string, cabeçalhos de autenticação ou dados pessoais.
            long milliseconds=(System.nanoTime()-started)/1_000_000;
            if(response.getStatus()>=500 || response.getStatus()==429 || milliseconds>=1000) {
                Object pattern=request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                LOG.info("requestId={} route={} status={} durationMs={}",id,
                        pattern==null?"unmatched":pattern,response.getStatus(),milliseconds);
            }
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
