package com.stockflow.inventory.domain;
import com.stockflow.identity.application.IdentityFailure;
import java.math.BigDecimal;
import java.util.regex.Pattern;

/** A escala é validada antes da escrita: nem JDBC nem PostgreSQL podem arredondar silenciosamente. */
public final class Quantity {
    private Quantity() {}
    private static final Pattern FORMAT=Pattern.compile("^(0|[1-9][0-9]{0,12})(\\.[0-9]{1,6})?$");
    private static final BigDecimal MAX=new BigDecimal("9999999999999.999999");

    public static BigDecimal parse(String raw,boolean fractional,boolean positive) {
        if(raw==null || !FORMAT.matcher(raw).matches()) throw IdentityFailure.validation("Quantidade decimal inválida; use string com até 13 dígitos inteiros e 6 decimais.");
        BigDecimal value=new BigDecimal(raw);
        if(positive && value.signum()<=0) throw IdentityFailure.validation("Quantidade da movimentação deve ser positiva.");
        if(!fractional && value.stripTrailingZeros().scale()>0) throw IdentityFailure.validation("Unidade indivisível não permite frações.");
        return value;
    }

    public static BigDecimal apply(BigDecimal before,BigDecimal delta) {
        BigDecimal after=before.add(delta);
        if(after.signum()<0) throw IdentityFailure.conflict("INSUFFICIENT_STOCK","Saldo insuficiente.");
        if(after.compareTo(MAX)>0 || after.scale()>6) throw IdentityFailure.conflict("STOCK_LIMIT","Saldo excede o limite numérico.");
        return after;
    }
    public static String text(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
}
