package com.stockflow.shared.infrastructure.security;

import com.stockflow.identity.application.IdentityFailure;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.util.Collections;
import java.util.Set;

/** Guardas exclusivas do adaptador UI; a REST API permanece Bearer/API Key, sem cookies. */
final class BrowserUiSecurity {
    static final Set<String> ASSETS=Set.of("/","/ui","/ui/","/ui/index.html","/ui/styles.css","/ui/app.js",
            "/ui/api.js","/ui/alerts.js","/ui/dom.js");
    static final Set<String> SESSION=Set.of("/ui/session/login","/ui/session/refresh","/ui/session/logout");
    private BrowserUiSecurity(){}

    static void headers(HttpServletResponse r){
        r.setHeader("Content-Security-Policy","default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' blob:; connect-src 'self'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'; object-src 'none'");
        r.setHeader("Referrer-Policy","no-referrer");
        r.setHeader("Permissions-Policy","camera=(self), microphone=(), geolocation=()");
        r.setHeader("Cache-Control","no-store");
        r.setHeader("X-Content-Type-Options","nosniff");
    }
    private static String authority(HttpServletRequest r){
        String name=r.getServerName();
        if(name.contains(":")&&!name.startsWith("["))name="["+name+"]";
        int port=r.getServerPort();
        boolean standard=("http".equals(r.getScheme())&&port==80)||("https".equals(r.getScheme())&&port==443);
        return r.getScheme()+"://"+name+(standard?"":":"+port);
    }
    private static String normalized(String value){
        try{
            URI u=URI.create(value);
            if(u.getHost()==null||u.getUserInfo()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null||
                    (u.getRawPath()!=null&&!u.getRawPath().isEmpty())||!("http".equalsIgnoreCase(u.getScheme())||"https".equalsIgnoreCase(u.getScheme())))
                throw new IllegalArgumentException();
            String scheme=u.getScheme().toLowerCase(java.util.Locale.ROOT),host=u.getHost().toLowerCase(java.util.Locale.ROOT);
            int port=u.getPort();
            if(port==80&&scheme.equals("http")||port==443&&scheme.equals("https"))port=-1;
            return scheme+"://"+host+(port==-1?"":":"+port);
        }catch(IllegalArgumentException e){throw IdentityFailure.forbidden();}
    }
    static void guard(HttpServletRequest r,String configuredOrigin){
        // Cabeçalho não simples + CORS não habilitado bloqueiam POSTs de sites terceiros.
        var markers=Collections.list(r.getHeaders("X-StockFlow-UI"));
        if(markers.size()!=1||!"1".equals(markers.getFirst())||r.getHeader("Authorization")!=null||r.getHeader("X-API-Key")!=null)
            throw IdentityFailure.forbidden();
        var fetch=r.getHeader("Sec-Fetch-Site");
        if(fetch!=null&&!"same-origin".equals(fetch))throw IdentityFailure.forbidden();
        var origins=Collections.list(r.getHeaders("Origin"));
        if(origins.size()>1)throw IdentityFailure.forbidden();
        if(!origins.isEmpty()){
            String expected=normalized(configuredOrigin.isBlank()?authority(r):configuredOrigin);
            if(!expected.equals(normalized(origins.getFirst())))throw IdentityFailure.forbidden();
        }
    }
}
