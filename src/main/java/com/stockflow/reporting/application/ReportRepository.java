package com.stockflow.reporting.application;

import com.stockflow.reporting.domain.ReportData.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/** Cada consulta é limitada por empresa e devolve até limite+1 linhas para detectar excesso. */
public interface ReportRepository {
    List<Row> rows(UUID tenant,Kind kind,Filter filter,LocalDate today,Instant from,Instant toExclusive,ZoneId zone,int limit);
}
