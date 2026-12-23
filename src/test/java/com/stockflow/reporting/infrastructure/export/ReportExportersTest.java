package com.stockflow.reporting.infrastructure.export;

import com.stockflow.reporting.application.ReportThumbnails;
import com.stockflow.reporting.domain.ReportData.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

class ReportExportersTest {
    private Snapshot snapshot(Kind kind,List<Row> rows,Map<UUID,Photo> photos){
        return new Snapshot(kind,"Comércio de Teste",ZoneId.of("America/Recife"),Instant.parse("2026-12-23T12:00:00Z"),
                new Filter(LocalDate.parse("2026-12-01"),LocalDate.parse("2026-12-31"),null,null),"Todos","Todas",rows,photos);
    }
    @Test void generatesPaginatedPdfWithPhotoAndPortugueseGlyphs()throws Exception{
        var png=new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(60,40,BufferedImage.TYPE_INT_RGB),"png",png);
        var photo=new ReportThumbnails().jpeg(png.toByteArray());
        UUID product=UUID.randomUUID();
        var rows=new ArrayList<Row>();
        for(int i=1;i<=30;i++) rows.add(new Row(List.of("Queijo São João "+i,"SKU-"+i,"un","Laticínios","Principal","LOTE-"+i,
                "2026-12-24","4","5","2026-12-23 09:00:00 -03:00","Crítico","Não","Saldo + observação"),product,null));
        byte[] bytes=new PdfReportExporter().render(snapshot(Kind.EXPIRATIONS,rows,Map.of(product,new Photo(photo,false))),System.nanoTime());
        try(var pdf=Loader.loadPDF(bytes)){
            assertThat(pdf.getNumberOfPages()).isGreaterThan(1);
            String text=new PDFTextStripper().getText(pdf);
            assertThat(text).contains("Comércio de Teste","Queijo São João 30","LOTE-30","Crítico","Página 2");
            boolean hasImage=false;
            for(var key:pdf.getPage(0).getResources().getXObjectNames())
                if(pdf.getPage(0).getResources().getXObject(key) instanceof PDImageXObject)hasImage=true;
            assertThat(hasImage).isTrue();
        }
    }
    @Test void csvEscapesFormulasQuotesAndPreservesSignedDecimals(){
        var row=new Row(List.of("2026-12-23","DISCARD","UUID","  =1+1","@SKU","un","Categoria","Local","LOTE","-2.5","4","1.5","EXPLICIT","Nota \"com aspas\"",""),null,null);
        String csv=new String(new CsvReportExporter().render(snapshot(Kind.LOSSES,List.of(row),Map.of()),System.nanoTime()),StandardCharsets.UTF_8);
        assertThat(csv).startsWith("\ufeff\"Instante\"").contains("\"'  =1+1\"","\"'@SKU\"","\"-2.5\"","\"Nota \"\"com aspas\"\"\"").endsWith("\r\n");
        assertThat(CsvReportExporter.neutralize("\t+CMD")).startsWith("'");
    }
    @Test void emptyReportIsAValidPdfAndCsvHeader(){
        var s=snapshot(Kind.EXPIRATIONS,List.of(),Map.of());
        try(var pdf=Loader.loadPDF(new PdfReportExporter().render(s,System.nanoTime()))){
            assertThat(pdf.getNumberOfPages()).isEqualTo(1);
            assertThat(new PDFTextStripper().getText(pdf)).contains("Nenhum registro");
        }catch(java.io.IOException e){throw new AssertionError(e);}
        assertThat(new String(new CsvReportExporter().render(s,System.nanoTime()),StandardCharsets.UTF_8).lines().count()).isEqualTo(1);
    }
}
