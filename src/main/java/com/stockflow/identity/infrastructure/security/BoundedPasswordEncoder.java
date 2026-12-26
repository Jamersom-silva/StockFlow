package com.stockflow.identity.infrastructure.security;

import com.stockflow.identity.application.IdentityFailure;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/** Argon2 é intensivo em memória: limita simultaneidade sem fila ilimitada de hashes. */
final class BoundedPasswordEncoder implements PasswordEncoder {
    private final PasswordEncoder delegate;
    private final Semaphore slots;

    BoundedPasswordEncoder(PasswordEncoder delegate,int concurrency) {
        if(concurrency<1) throw new IllegalArgumentException("Password concurrency must be positive.");
        this.delegate=delegate; this.slots=new Semaphore(concurrency);
    }

    private <T> T bounded(Supplier<T> operation) {
        if(!slots.tryAcquire()) throw new IdentityFailure(429,"AUTH_BUSY","Autenticação ocupada. Tente novamente.");
        try { return operation.get(); }
        finally { slots.release(); }
    }
    @Override public String encode(CharSequence raw) { return bounded(()->delegate.encode(raw)); }
    @Override public boolean matches(CharSequence raw,String encoded) { return bounded(()->delegate.matches(raw,encoded)); }
    @Override public boolean upgradeEncoding(String encoded) { return delegate.upgradeEncoding(encoded); }
}
