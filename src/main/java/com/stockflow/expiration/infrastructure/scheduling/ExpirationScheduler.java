package com.stockflow.expiration.infrastructure.scheduling;

import com.stockflow.expiration.application.AlertEvaluator;
import com.stockflow.expiration.application.ExpirationRepository;
import com.stockflow.inventory.application.InventoryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import java.util.UUID;

/** Startup e execução periódica. Cada tenant em sua transação; falha de um não impede os demais. */
@Component
@EnableScheduling
@ConditionalOnWebApplication(type=ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name="stockflow.expiration.scheduler-enabled",havingValue="true",matchIfMissing=true)
public class ExpirationScheduler {
    private static final Logger LOG=LoggerFactory.getLogger(ExpirationScheduler.class);
    private final ExpirationRepository repo;
    private final InventoryRepository inventory;
    private final AlertEvaluator evaluator;
    private final TransactionTemplate transactions;
    public ExpirationScheduler(ExpirationRepository repo,InventoryRepository inventory,AlertEvaluator evaluator,PlatformTransactionManager manager){
        this.repo=repo;this.inventory=inventory;this.evaluator=evaluator;this.transactions=new TransactionTemplate(manager);
    }
    // Periodicidade de 15 minutos cobre virada de data em todos os fusos; polling da UI é independente.
    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(initialDelayString="${stockflow.expiration.scan-interval-ms:900000}",fixedDelayString="${stockflow.expiration.scan-interval-ms:900000}")
    public void scan(){
        UUID after=null;
        while(true) {
            var tenants=repo.activeTenantsAfter(after,100);
            if(tenants.isEmpty())return;
            for(UUID tenant:tenants) {
                try {
                    transactions.executeWithoutResult(status->{
                        if(inventory.lockTenant(tenant,true).isPresent())evaluator.reconcile(tenant,null);
                    });
                } catch(RuntimeException ex) {
                    // Não registrar dados de produto, quantidades, notas ou credenciais no log.
                    LOG.error("Falha na reavaliação periódica de alertas de uma empresa: {}",ex.getClass().getSimpleName());
                }
            }
            after=tenants.getLast();
        }
    }
}
