package com.stockflow.inventory.domain;

import com.stockflow.identity.application.IdentityFailure;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.assertj.core.api.Assertions.*;

class QuantityTest {
    @Test
    void validatesPrecisionIndivisibilityAndFormat() {
        // Exatidão decimal, sem notação científica, sinal ou arredondamento.
        assertThat(Quantity.text(Quantity.parse("2.500000",true,true))).isEqualTo("2.5");
        assertThat(Quantity.text(Quantity.parse("2.000",false,true))).isEqualTo("2");
        for(String invalid:new String[]{"1.0000001","-1","+1","01","1e3","10000000000000","0"," 1"})
            assertThatThrownBy(()->Quantity.parse(invalid,true,true)).isInstanceOf(IdentityFailure.class);
        assertThatThrownBy(()->Quantity.parse("1.5",false,true)).isInstanceOf(IdentityFailure.class);
        assertThat(Quantity.text(Quantity.parse("0",true,false))).isEqualTo("0");
    }
    @Test
    void guardsNegativeAndOverflowWithoutRounding() {
        assertThat(Quantity.apply(new BigDecimal("2.5"),new BigDecimal("-2.5"))).isEqualByComparingTo(BigDecimal.ZERO);
        assertThatThrownBy(()->Quantity.apply(BigDecimal.ONE,new BigDecimal("-1.000001"))).isInstanceOf(IdentityFailure.class);
        assertThatThrownBy(()->Quantity.apply(new BigDecimal("9999999999999.999999"),new BigDecimal("0.000001"))).isInstanceOf(IdentityFailure.class);
    }
}
