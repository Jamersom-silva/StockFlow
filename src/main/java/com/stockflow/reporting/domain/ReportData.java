package com.stockflow.reporting.domain;

import com.stockflow.catalog.domain.CatalogData.ImageRef;
import java.time.*;
import java.util.*;

/** Dados do relatório, independentes de HTTP, SQL e PDFBox. */
public final class ReportData {
    private ReportData() {}
    public enum Format {pdf,csv}
    public record PdfColumn(String title,int weight,int... fields) {}
    public enum Kind {
        EXPIRATIONS("validade","Relatório de validades",
                List.of("Produto","SKU","Unidade","Categoria","Local","Lote","Validade","Saldo registrado","Quantidade observada","Última conferência","Urgência","Observação desatualizada","Origem da quantidade"),
                List.of(new PdfColumn("Produto / SKU / unidade",153,0,1,2),new PdfColumn("Categoria / local",100,3,4),
                        new PdfColumn("Lote / validade",100,5,6),new PdfColumn("Saldo registrado",85,7),new PdfColumn("Qtd. observada",85,8),
                        new PdfColumn("Última conferência",110,9,11),new PdfColumn("Urgência / origem",105,10,12)), -1,true,
                Set.of(7,8),"Evidência corrente de lotes EXPIRY com saldo ou observação positiva; não reconstitui estoque histórico."),
        INVENTORY("estoque","Relatório de estoque",
                List.of("Produto","SKU","Unidade","Categoria","Local","Lote","Saldo registrado","Atualização","Situação"),
                List.of(new PdfColumn("Produto / SKU / unidade",185,0,1,2),new PdfColumn("Categoria / local",150,3,4),
                        new PdfColumn("Lote",100,5),new PdfColumn("Saldo registrado",100,6),new PdfColumn("Atualização",130,7),new PdfColumn("Situação",100,8)), -1,false,
                Set.of(6),"Posições contábeis existentes, inclusive saldo zero; produtos apenas de validade não têm saldo fictício."),
        MOVEMENTS("movimentos","Relatório de movimentações",
                List.of("Instante","Tipo","Movimento","Produto","SKU","Unidade","Categoria","Local","Lote","Variação","Saldo anterior","Saldo posterior","Alocação","Motivo","Movimento original"),
                List.of(new PdfColumn("Instante / tipo",105,0,1),new PdfColumn("Produto / SKU / unidade",160,3,4,5),new PdfColumn("Categoria / local / lote",125,6,7,8),
                        new PdfColumn("Variação",95,9),new PdfColumn("Anterior",95,10),new PdfColumn("Posterior",95,11),new PdfColumn("Alocação",100,12)),13,false,
                Set.of(9,10,11),"Uma linha por posição movimentada; transferências têm duas pernas. Nomes/categorias são os atuais."),
        LOSSES("perdas","Relatório de perdas",
                List.of("Instante","Tipo","Movimento","Produto","SKU","Unidade","Categoria","Local","Lote","Perda líquida","Saldo anterior","Saldo posterior","Alocação","Motivo","Movimento original"),
                List.of(new PdfColumn("Instante / tipo",105,0,1),new PdfColumn("Produto / SKU / unidade",160,3,4,5),new PdfColumn("Categoria / local / lote",125,6,7,8),
                        new PdfColumn("Perda líquida",95,9),new PdfColumn("Anterior",95,10),new PdfColumn("Posterior",95,11),new PdfColumn("Alocação",100,12)),13,false,
                Set.of(9,10,11),"Somente descarte explícito e suas reversões; reversão subtrai perda no seu próprio período. Sem valor financeiro."),
        INSPECTIONS("conferencias","Relatório de conferências",
                List.of("Instante","Conferência","Produto","SKU","Unidade","Categoria","Local","Lote","Quantidade observada","Modo no registro","Usuário","Notas"),
                List.of(new PdfColumn("Instante",120,0),new PdfColumn("Produto / SKU / unidade",175,2,3,4),new PdfColumn("Categoria / local",155,5,6),
                        new PdfColumn("Lote",105,7),new PdfColumn("Qtd. observada",115,8),new PdfColumn("Modo",105,9)),11,false,
                Set.of(8),"Histórico de observações físicas; não constitui movimento ou saldo contábil.");

        public final String fileName,title;
        public final List<String> columns;
        public final List<PdfColumn> pdfColumns;
        public final int detailIndex;
        public final boolean photos;
        public final Set<Integer> decimalColumns;
        public final String explanation;
        Kind(String fileName,String title,List<String> columns,List<PdfColumn> pdfColumns,int detailIndex,boolean photos,
             Set<Integer> decimalColumns,String explanation) {
            this.fileName=fileName;this.title=title;this.columns=columns;this.pdfColumns=pdfColumns;
            this.detailIndex=detailIndex;this.photos=photos;this.decimalColumns=decimalColumns;this.explanation=explanation;
        }
        public boolean dated(){return this!=INVENTORY;}
    }
    public record Filter(LocalDate from,LocalDate to,UUID locationId,UUID categoryId) {}
    public record Row(List<String> values,UUID productId,ImageRef image) {
        public Row {values=List.copyOf(values);}
    }
    public record Photo(byte[] jpeg,boolean unavailable) {}
    public record Snapshot(Kind kind,String company,ZoneId zone,Instant generatedAt,Filter filter,String location,String category,
                           List<Row> rows,Map<UUID,Photo> photos) {}
    public record Export(byte[] bytes,String filename,Format format) {}
}
