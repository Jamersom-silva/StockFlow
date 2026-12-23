package com.stockflow.reporting.application;
import com.stockflow.reporting.domain.ReportData.Snapshot;

/** A renderização não consulta banco, rede ou usuário. */
public interface ReportExporter {
    byte[] render(Snapshot snapshot,long started);
}
