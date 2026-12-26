package com.stockflow.identity.infrastructure.security;

import com.stockflow.identity.application.IdentityFailure;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Prova que saturação não executa novos hashes e que falhas liberam o slot. */
class BoundedPasswordEncoderTest {
    @Test void rejectsOverloadAndReleasesPermit() throws Exception {
        var delegate=mock(PasswordEncoder.class);
        var started=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        when(delegate.matches("busy","hash")).thenAnswer(call->{
            started.countDown();
            if(!release.await(5,TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
            return true;
        });
        when(delegate.encode("new")).thenReturn("newHash");
        when(delegate.encode("fail")).thenThrow(new IllegalStateException("test"));
        var encoder=new BoundedPasswordEncoder(delegate,1);
        try(var executor=Executors.newSingleThreadExecutor()) {
            var pending=executor.submit(()->encoder.matches("busy","hash"));
            try {
                assertThat(started.await(5,TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(()->encoder.encode("new")).isInstanceOf(IdentityFailure.class)
                        .extracting(e->((IdentityFailure)e).status()).isEqualTo(429);
                verify(delegate,never()).encode("new");
            } finally { release.countDown(); }
            assertThat(pending.get(5,TimeUnit.SECONDS)).isTrue();
        }
        assertThatThrownBy(()->encoder.encode("fail")).isInstanceOf(IllegalStateException.class);
        assertThat(encoder.encode("new")).isEqualTo("newHash");
    }
}
