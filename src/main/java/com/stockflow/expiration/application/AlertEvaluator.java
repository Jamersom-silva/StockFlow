package com.stockflow.expiration.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Compartilhado por estoque, identidade, conferência e scheduler, na mesma transação e trava de tenant. */
@Service
public class AlertEvaluator {
    private final ExpirationRepository repository;
    private final Clock clock;
    public AlertEvaluator(ExpirationRepository repository,Clock clock) {this.repository=repository;this.clock=clock;}
    @Transactional(propagation=Propagation.MANDATORY)
    public void reconcile(UUID tenant,UUID variant) {
        repository.reconcile(tenant,variant,clock.instant().truncatedTo(ChronoUnit.MICROS));
    }
}
