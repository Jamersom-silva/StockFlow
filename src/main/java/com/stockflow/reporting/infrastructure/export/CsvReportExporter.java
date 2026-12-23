package com.stockflow.reporting.infrastructure.export;

import com.stockflow.reporting.application.ReportExporter;
import com.stockflow.reporting.application.ReportLimits;
import com.stockflow.reporting.domain.ReportData.*;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** CSV UTF-8 (BOM, CRLF, vírgula, aspas duplas). Células livres não executam fórmulas. */
@Component
public class CsvReportExporter implements ReportExporter {
    @Override public byte[] render(Snapshot snapshot,long started){
        var out=new StringBuilder("\ufeff");
        append(out,snapshot.kind().columns,Set.of());
        for(Row row:snapshot.rows()){
            ReportLimits.deadline(started);
            append(out,row.values(),snapshot.kind().decimalColumns);
        }
        byte[] bytes=out.toString().getBytes(StandardCharsets.UTF_8);
        if(bytes.length>ReportLimits.MAX_BYTES)throw ReportLimits.limit("Relatório excede o tamanho permitido.");
        return bytes;
    }
    private static void append(StringBuilder out,List<String> values,Set<Integer> decimals){
        for(int i=0;i<values.size();i++){
            if(i>0)out.append(',');
            String value=values.get(i);
            // Apenas decimais vindos de BigDecimal são confiáveis como valor numérico, mesmo negativos.
            if(!decimals.contains(i) || !value.matches("-?(0|[1-9][0-9]*)(\\.[0-9]{1,6})?"))
                value=neutralize(value);
            out.append('"').append(value.replace("\"","\"\"")).append('"');
        }
        out.append("\r\n");
    }
    static String neutralize(String value){
        if(value.isEmpty())return value;
        int cp=value.codePoints().dropWhile(c->Character.isWhitespace(c)||Character.isSpaceChar(c)||Character.isISOControl(c)||Character.getType(c)==Character.FORMAT)
                .findFirst().orElse(0);
        // Também protege fórmulas precedidas por espaços/controles e células com tabulação inicial.
        return cp=='=' || cp=='+' || cp=='-' || cp=='@' || value.charAt(0)=='\t' || value.charAt(0)=='\r' || value.charAt(0)=='\n'
                ?"'"+value:value;
    }
}
