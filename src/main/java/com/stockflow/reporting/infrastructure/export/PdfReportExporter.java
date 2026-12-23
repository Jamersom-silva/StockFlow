package com.stockflow.reporting.infrastructure.export;

import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.reporting.application.ReportExporter;
import com.stockflow.reporting.application.ReportLimits;
import com.stockflow.reporting.domain.ReportData.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.*;
import org.springframework.stereotype.Component;
import java.awt.Color;
import java.io.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** PDF paginado, fonte incorporada, imagens reduzidas e nunca carregadas por URL. */
@Component
public class PdfReportExporter implements ReportExporter {
    private static final String FONT="/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf";
    private static final PDRectangle PAGE=new PDRectangle(PDRectangle.A4.getHeight(),PDRectangle.A4.getWidth());
    private static final float MARGIN=28,WIDTH=PAGE.getWidth()-2*MARGIN,BOTTOM=38,PHOTO_WIDTH=54;
    private static final float TEXT=9.5f,LEADING=12,PAD=5;
    private static final Color INK=new Color(27,39,47),MUTED=new Color(76,91,99),GREEN=new Color(13,104,90),
            PALE=new Color(241,247,247),BORDER=new Color(214,224,225);
    private static final DateTimeFormatter EMISSION=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss XXX");

    @Override public byte[] render(Snapshot data,long started){
        // A fonte Liberation Sans vem do próprio PDFBox, sem dependência de fontes instaladas no host.
        try(var doc=new PDDocument();var resource=PDType0Font.class.getResourceAsStream(FONT)){
            if(resource==null)throw new IOException("Fonte indisponível");
            var font=PDType0Font.load(doc,resource);
            doc.getDocumentInformation().setTitle("StockFlow - "+data.kind().title);
            doc.getDocumentInformation().setCreator("StockFlow");
            try(var table=new Table(doc,font,data,started)){table.render();}
            try(var out=new BoundedBytes()){
                doc.save(out);return out.toByteArray();
            }
        }catch(IOException e){
            throw new IdentityFailure(500,"REPORT_GENERATION_FAILURE","Não foi possível gerar o PDF.");
        }
    }
    private static final class BoundedBytes extends ByteArrayOutputStream {
        private void require(int n){if(n<0 || (long)count+n>ReportLimits.MAX_BYTES)throw ReportLimits.limit("PDF excede o tamanho permitido. Reduza os filtros.");}
        @Override public synchronized void write(int b){require(1);super.write(b);}
        @Override public synchronized void write(byte[] b,int off,int len){require(len);super.write(b,off,len);}
    }

    private static final class Table implements AutoCloseable {
        private final PDDocument doc;
        private final PDType0Font font;
        private final Snapshot data;
        private final long started;
        private final List<PdfColumn> cols;
        private final float[] widths;
        private final Map<Integer,String> glyphs=new HashMap<>();
        private final Map<String,Float> advances=new HashMap<>();
        private final Map<UUID,PDImageXObject> images=new HashMap<>();
        private PDPageContentStream stream;
        private float y;
        private int page,number;
        Table(PDDocument doc,PDType0Font font,Snapshot data,long started){
            this.doc=doc;this.font=font;this.data=data;this.started=started;this.cols=data.kind().pdfColumns;
            this.widths=new float[cols.size()];
            int total=cols.stream().mapToInt(PdfColumn::weight).sum();
            float available=WIDTH-(data.kind().photos?PHOTO_WIDTH:0);
            for(int i=0;i<cols.size();i++)widths[i]=available*cols.get(i).weight()/total;
        }
        void render()throws IOException{
            nextPage();
            if(data.rows().isEmpty()){
                text(MARGIN+PAD,y-17,"Nenhum registro corresponde aos filtros.",TEXT,MUTED);
                return;
            }
            for(Row row:data.rows()){
                ReportLimits.deadline(started);
                write(row);
            }
        }

        // Fonte incorpora caracteres comuns do português. Glifos ausentes viram ?; CSV conserva Unicode.
        private String glyph(int cp)throws IOException{
            var cached=glyphs.get(cp);if(cached!=null)return cached;
            String value=Character.isISOControl(cp) || Character.getType(cp)==Character.FORMAT?" ":new String(Character.toChars(cp));
            try{font.encode(value);}catch(IllegalArgumentException e){value="?";}
            if(glyphs.size()<8192)glyphs.put(cp,value);
            return value;
        }
        private String clean(String s)throws IOException{
            var builder=new StringBuilder();
            for(int cp:s.replace("\r\n","\n").replace('\r','\n').codePoints().toArray()){
                if(cp=='\n')builder.append('\n');else builder.append(glyph(cp));
            }
            return builder.toString();
        }
        private float width(String value,float size)throws IOException{
            Float w=advances.get(value);
            if(w==null){w=font.getStringWidth(value)/1000f;if(advances.size()<8192)advances.put(value,w);}
            return w*size;
        }
        private List<String> lines(String content,float limit,float size)throws IOException{
            var result=new ArrayList<String>();
            for(String paragraph:clean(content).split("\n",-1)){
                var line=new StringBuilder();float used=0;
                for(int cp:paragraph.codePoints().toArray()){
                    String charText=new String(Character.toChars(cp));float step=width(charText,size);
                    if(used+step>limit && !line.isEmpty()){
                        // Quebra em palavra se houver espaço; tokens longos (SKU/UUID) quebram por caractere.
                        int split=line.lastIndexOf(" ");
                        if(split>0){
                            String carry=line.substring(split+1);
                            result.add(line.substring(0,split));line.setLength(0);line.append(carry);
                            used=font.getStringWidth(carry)/1000f*size;
                            if(used+step>limit && !line.isEmpty()){
                                result.add(line.toString());line.setLength(0);used=0;
                            }
                        }else{result.add(line.toString());line.setLength(0);used=0;}
                    }
                    if(line.isEmpty() && charText.equals(" "))continue;
                    line.append(charText);used+=step;
                }
                result.add(line.toString());
            }
            return result;
        }
        private void text(float x,float baseline,String value,float size,Color color)throws IOException{
            stream.setNonStrokingColor(color);stream.beginText();stream.setFont(font,size);
            stream.newLineAtOffset(x,baseline);stream.showText(value);stream.endText();
        }
        private void block(float x,float baseline,List<String> values,float size,Color color)throws IOException{
            for(String value:values){text(x,baseline,value,size,color);baseline-=LEADING;}
        }
        private void fill(float x,float bottom,float width,float height,Color color)throws IOException{
            stream.setNonStrokingColor(color);stream.addRect(x,bottom,width,height);stream.fill();
        }
        private void line(float x1,float y1,float x2,float y2)throws IOException{
            stream.setStrokingColor(BORDER);stream.setLineWidth(.45f);stream.moveTo(x1,y1);stream.lineTo(x2,y2);stream.stroke();
        }

        // Repetimos título, filtros, legenda e cabeçalho da tabela em cada página.
        private void nextPage()throws IOException{
            if(stream!=null)stream.close();
            var p=new PDPage(PAGE);doc.addPage(p);stream=new PDPageContentStream(doc,p);page++;
            float top=PAGE.getHeight()-MARGIN;
            fill(MARGIN,top-5,WIDTH,5,GREEN);
            text(MARGIN,top-24,"StockFlow | "+clean(data.kind().title),18,GREEN);
            y=top-45;
            headerLine("Empresa: "+data.company()+" | "+data.rows().size()+" registro(s)");
            headerLine("Emissão: "+EMISSION.format(data.generatedAt().atZone(data.zone()))+" ("+data.zone()+")");
            String period=data.kind().dated()?data.filter().from()+" a "+data.filter().to():"Posição corrente";
            headerLine("Período: "+period+" | Local: "+data.location()+" | Categoria: "+data.category());
            headerLine(data.kind().explanation);
            headerLine("— = não informado/não aplicável. Glifos sem suporte aparecem como ?. CSV mantém o conteúdo Unicode.");
            y-=6;
            float headerHeight=30;
            fill(MARGIN,y-headerHeight,WIDTH,headerHeight,GREEN);
            float x=MARGIN;
            if(data.kind().photos){text(x+PAD,y-18,"Foto",TEXT,Color.WHITE);x+=PHOTO_WIDTH;}
            for(int i=0;i<cols.size();i++){
                var ls=lines(cols.get(i).title(),widths[i]-2*PAD,TEXT);
                block(x+PAD,y-11,ls,TEXT,Color.WHITE);x+=widths[i];
            }
            y-=headerHeight;
            // Rodapé discreto; título/filtros permanecem mesmo numa impressão de página separada.
            line(MARGIN,28,PAGE.getWidth()-MARGIN,28);
            text(MARGIN,15,"StockFlow • "+clean(data.kind().title),8,MUTED);
            text(PAGE.getWidth()-MARGIN-72,15,"Página "+page,8,MUTED);
        }
        private void headerLine(String value)throws IOException{
            var ls=lines(value,WIDTH,9.5f);
            block(MARGIN,y,ls,9.5f,MUTED);y-=ls.size()*LEADING;
        }
        private static String shown(String value){return value.isBlank()?"—":value;}
        private String cell(Row row,PdfColumn col){
            var out=new ArrayList<String>();int n=0;
            for(int field:col.fields()){
                String value=shown(row.values().get(field));
                out.add(n++==0?value:data.kind().columns.get(field)+": "+value);
            }
            return String.join("\n",out);
        }
        private String detail(Row r){
            var v=r.values();
            return switch(data.kind()){
                case MOVEMENTS,LOSSES -> "Movimento: "+v.get(2)+" | Original: "+shown(v.get(14))+" | Motivo: "+shown(v.get(13));
                case INSPECTIONS -> "Conferência: "+v.get(1)+" | Usuário: "+v.get(10)+" | Notas: "+shown(v.get(11));
                default -> "";
            };
        }
        private void write(Row row)throws IOException{
            List<List<String>> cells=new ArrayList<>();int maxLines=1;
            for(int i=0;i<cols.size();i++){
                var wrapped=lines(cell(row,cols.get(i)),widths[i]-2*PAD,TEXT);
                cells.add(wrapped);maxLines=Math.max(maxLines,wrapped.size());
            }
            String extra=detail(row);
            var details=extra.isBlank()?List.<String>of():lines(extra,WIDTH-2*PAD,8.5f);
            float mainHeight=Math.max(maxLines*LEADING+2*PAD,data.kind().photos?PHOTO_WIDTH:29);
            float height=mainHeight+(details.isEmpty()?0:details.size()*LEADING+PAD);
            if(y-height<BOTTOM)nextPage();
            if(y-height<BOTTOM)throw ReportLimits.limit("Uma linha não cabe na página. Revise campos muito longos ou reduza os filtros.");
            number++;
            if(number%2==0)fill(MARGIN,y-height,WIDTH,height,PALE);
            float x=MARGIN;
            if(data.kind().photos){photo(row,x,y,mainHeight);x+=PHOTO_WIDTH;}
            for(int i=0;i<cells.size();i++){
                block(x+PAD,y-PAD-TEXT,cells.get(i),TEXT,INK);
                x+=widths[i];
            }
            if(!details.isEmpty()){
                line(MARGIN,y-mainHeight,MARGIN+WIDTH,y-mainHeight);
                block(MARGIN+PAD,y-mainHeight-9,details,8.5f,MUTED);
            }
            y-=height;line(MARGIN,y,MARGIN+WIDTH,y);
        }
        private void photo(Row row,float x,float top,float height)throws IOException{
            var photo=data.photos().get(row.productId());
            if(photo==null || photo.unavailable() || photo.jpeg()==null){
                block(x+PAD,top-14,lines(photo!=null && photo.unavailable()?"Foto indisponível":"Sem foto",PHOTO_WIDTH-2*PAD,8),8,MUTED);
                return;
            }
            var image=images.get(row.productId());
            if(image==null){image=JPEGFactory.createFromByteArray(doc,photo.jpeg());images.put(row.productId(),image);}
            float scale=Math.min((PHOTO_WIDTH-2*PAD)/image.getWidth(),(PHOTO_WIDTH-2*PAD)/image.getHeight());
            float w=scale*image.getWidth(),h=scale*image.getHeight();
            stream.drawImage(image,x+(PHOTO_WIDTH-w)/2,top-(height+h)/2,w,h);
        }
        @Override public void close()throws IOException{if(stream!=null){stream.close();stream=null;}}
    }
}
