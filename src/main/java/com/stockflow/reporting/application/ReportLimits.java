package com.stockflow.reporting.application;

import com.stockflow.identity.application.IdentityFailure;
import java.time.Duration;

/** Limites síncronos iniciais; nunca retornar relatório truncado como se estivesse completo. */
public final class ReportLimits {
    private ReportLimits(){}
    public static final int MAX_ROWS=1000,MAX_PHOTOS=100,MAX_BYTES=24*1024*1024;
    public static final long TIMEOUT_NANOS=Duration.ofSeconds(30).toNanos();
    public static void deadline(long started){
        if(System.nanoTime()-started>TIMEOUT_NANOS)throw new IdentityFailure(503,"REPORT_TIMEOUT","Relatório demorou demais. Reduza os filtros e tente novamente.");
    }
    public static IdentityFailure limit(String message){return new IdentityFailure(422,"REPORT_LIMIT",message);}
}
