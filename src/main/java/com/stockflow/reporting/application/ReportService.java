package com.stockflow.reporting.application;

import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.identity.domain.Role;
import com.stockflow.identity.infrastructure.security.AuthRateLimiter;
import com.stockflow.reporting.domain.ReportData.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionTimedOutException;
import java.util.concurrent.Semaphore;
import java.time.Clock;

/** Limitação por usuário e uma exportação por instância para evitar pressão de heap no self-hosting. */
@Service
public class ReportService {
    private final ReportSnapshotService source;
    private final ReportExporter pdf,csv;
    private final AuthRateLimiter limiter;
    private final Semaphore slot=new Semaphore(1);
    public ReportService(ReportSnapshotService source,@Qualifier("pdfReportExporter") ReportExporter pdf,
                         @Qualifier("csvReportExporter") ReportExporter csv,Clock clock){
        this.source=source;this.pdf=pdf;this.csv=csv;
        // Janela própria para exportações; a pressão de relatórios não esgota a tabela de login.
        this.limiter=new AuthRateLimiter(clock);
    }
    public Export export(IdentityPrincipal actor,Kind kind,Filter filter,Format format){
        if(actor.role()==Role.OPERATOR)throw IdentityFailure.forbidden();
        limiter.check("report:"+actor.companyId()+":"+actor.userId(),20);
        if(!slot.tryAcquire())throw new IdentityFailure(429,"REPORT_BUSY","Outra exportação em processamento. Tente novamente.");
        long start=System.nanoTime();
        try{
            var snapshot=source.capture(actor,kind,filter,format,start);
            byte[] bytes=(format==Format.pdf?pdf:csv).render(snapshot,start);
            ReportLimits.deadline(start);
            String name="stockflow-"+kind.fileName+"-"+snapshot.generatedAt().atZone(snapshot.zone()).toLocalDate()+"."+format.name();
            return new Export(bytes,name,format);
        }catch(QueryTimeoutException | TransactionTimedOutException ex){
            throw new IdentityFailure(503,"REPORT_TIMEOUT","Relatório demorou demais. Reduza os filtros e tente novamente.");
        }finally{slot.release();}
    }
}
