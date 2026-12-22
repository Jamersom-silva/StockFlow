package com.stockflow.identity.infrastructure.security;

import com.stockflow.identity.application.IdentityFailure;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Limitação inicial em memória, por janela fixa. Contagem limitada impede crescimento
 * indefinido por e-mails/IPs arbitrários. Em múltiplas réplicas, usar quota compartilhada.
 */
@Component
public class AuthRateLimiter {
    private final Map<String,Window> windows=new HashMap<>();
    private final Clock clock;
    private static final int MAX_KEYS=4096;
    private static final Duration WINDOW=Duration.ofMinutes(5);
    private record Window(Instant ends,int count) {}

    public AuthRateLimiter(Clock clock) { this.clock=clock; }

    public synchronized void check(String key,int limit) {
        var now=clock.instant();
        var previous=windows.get(key);
        if(previous==null || !previous.ends().isAfter(now)) {
            if(windows.size()>=MAX_KEYS) {
                windows.entrySet().removeIf(entry->!entry.getValue().ends().isAfter(now));
                if(windows.size()>=MAX_KEYS && !windows.containsKey(key)) throw limited();
            }
            windows.put(key,new Window(now.plus(WINDOW),1));
            return;
        }
        if(previous.count()>=limit) throw limited();
        windows.put(key,new Window(previous.ends(),previous.count()+1));
    }

    private static IdentityFailure limited() {
        return new IdentityFailure(429,"RATE_LIMITED","Muitas tentativas. Aguarde antes de repetir.");
    }
}
