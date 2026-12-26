package com.stockflow.ui.infrastructure.http;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import java.net.URI;

/** A interface é opcional e não altera o contrato /api/v1. */
@Hidden
@RestController
@ConditionalOnProperty(name="stockflow.ui.enabled",havingValue="true",matchIfMissing=true)
@ConditionalOnWebApplication(type=ConditionalOnWebApplication.Type.SERVLET)
public class UiController {
    @GetMapping({"/","/ui","/ui/"})
    public ResponseEntity<Void> entry(){
        return ResponseEntity.status(302).location(URI.create("/ui/index.html")).cacheControl(CacheControl.noStore()).build();
    }
}
