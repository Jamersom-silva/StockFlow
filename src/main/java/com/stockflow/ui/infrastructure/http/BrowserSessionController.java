package com.stockflow.ui.infrastructure.http;

import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.application.IdentityService;
import com.stockflow.identity.application.OpaqueTokens;
import com.stockflow.identity.domain.IdentityData.Tokens;
import com.stockflow.identity.infrastructure.http.IdentityRequests;
import com.stockflow.identity.infrastructure.security.AuthRateLimiter;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.time.Duration;
import java.util.Arrays;

/** Adaptador exclusivo da UI: JWT em memória, refresh HttpOnly restrito a /ui/session. */
@Hidden
@RestController
@RequestMapping("/ui/session")
@ConditionalOnProperty(name="stockflow.ui.enabled",havingValue="true",matchIfMissing=true)
@ConditionalOnWebApplication(type=ConditionalOnWebApplication.Type.SERVLET)
public class BrowserSessionController {
    static final String COOKIE="stockflow_ui_refresh";
    private final IdentityService identities;
    private final AuthRateLimiter limiter;
    private final boolean secure;
    public BrowserSessionController(IdentityService identities,AuthRateLimiter limiter,
            @Value("${stockflow.ui.secure-cookie:true}") boolean secure){
        this.identities=identities;this.limiter=limiter;this.secure=secure;
    }
    public record Access(String accessToken,String tokenType,long expiresIn) {}
    private static String requestId(HttpServletRequest r){return String.valueOf(r.getAttribute("stockflow.requestId"));}
    private static String refreshCookie(HttpServletRequest r){
        if(r.getCookies()==null)return null;
        var values=Arrays.stream(r.getCookies()).filter(c->COOKIE.equals(c.getName())).map(Cookie::getValue).toList();
        // Credencial ambígua nunca é escolhida arbitrariamente.
        if(values.size()>1)throw IdentityFailure.invalidCredential();
        return values.isEmpty()?null:values.getFirst();
    }
    private ResponseCookie cookie(String token,Duration age){
        return ResponseCookie.from(COOKIE,token).httpOnly(true).secure(secure).sameSite("Strict")
                .path("/ui/session").maxAge(age).build();
    }
    private ResponseEntity<Access> issued(Tokens tokens){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE,cookie(tokens.refreshToken(),Duration.ofDays(7)).toString())
                .body(new Access(tokens.accessToken(),tokens.tokenType(),tokens.expiresIn()));
    }
    @PostMapping("/login")
    public ResponseEntity<Access> login(@Valid @RequestBody IdentityRequests.Login body,HttpServletRequest r){
        // Mesma quota e caso de uso de login da API pública.
        limiter.check("account:"+OpaqueTokens.digest(IdentityService.normalizeEmail(body.email())),10);
        var previous=refreshCookie(r);
        var result=identities.login(body.email(),body.password(),body.companyId(),requestId(r));
        // Login bem-sucedido substitui a família anterior neste navegador.
        identities.logout(previous,requestId(r));
        return issued(result);
    }
    @PostMapping("/refresh")
    public ResponseEntity<Access> refresh(HttpServletRequest r,HttpServletResponse response){
        try{return issued(identities.refresh(refreshCookie(r),requestId(r)));}
        catch(IdentityFailure e){
            if(e.status()==401)response.addHeader(HttpHeaders.SET_COOKIE,cookie("",Duration.ZERO).toString());
            throw e;
        }
    }
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest r){
        identities.logout(refreshCookie(r),requestId(r));
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE,cookie("",Duration.ZERO).toString()).build();
    }
}
