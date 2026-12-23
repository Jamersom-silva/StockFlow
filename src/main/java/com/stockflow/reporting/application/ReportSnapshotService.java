package com.stockflow.reporting.application;

import com.stockflow.catalog.application.CatalogRepository;
import com.stockflow.catalog.application.PhotoStorage;
import com.stockflow.catalog.domain.CatalogData.ImageRef;
import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.application.IdentityService;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.identity.domain.Role;
import com.stockflow.inventory.application.InventoryRepository;
import com.stockflow.reporting.domain.ReportData.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Captura a visão consistente sob trava compartilhada; renderização ocorre depois do commit. */
@Service
public class ReportSnapshotService {
    private final ReportRepository repository;
    private final CatalogRepository catalog;
    private final InventoryRepository inventory;
    private final IdentityService identities;
    private final PhotoStorage photos;
    private final ReportThumbnails thumbnails;
    private final Clock clock;
    public ReportSnapshotService(ReportRepository repository,CatalogRepository catalog,InventoryRepository inventory,IdentityService identities,
                                 PhotoStorage photos,ReportThumbnails thumbnails,Clock clock){
        this.repository=repository;this.catalog=catalog;this.inventory=inventory;this.identities=identities;
        this.photos=photos;this.thumbnails=thumbnails;this.clock=clock;
    }

    @Transactional(timeout=28)
    public Snapshot capture(IdentityPrincipal actor,Kind kind,Filter filter,Format format,long started){
        UUID tenant=actor.companyId();
        String zoneName=inventory.lockTenant(tenant,false).orElseThrow(IdentityFailure::invalidCredential);
        var current=identities.current(tenant,actor.userId());
        if(current.authVersion()!=actor.authVersion())throw IdentityFailure.invalidCredential();
        if(current.role()==Role.OPERATOR)throw IdentityFailure.forbidden();
        ZoneId zone=ZoneId.of(zoneName);Instant now=clock.instant();
        LocalDate today=now.atZone(zone).toLocalDate();
        String company=identities.company(actor).name();
        String location=filter.locationId()==null?"Todos":inventory.location(tenant,filter.locationId()).orElseThrow(IdentityFailure::notFound).name();
        String category=filter.categoryId()==null?"Todas":catalog.category(tenant,filter.categoryId()).orElseThrow(IdentityFailure::notFound).name();
        Instant from=null,toExclusive=null;
        if(kind.dated()){
            if(filter.from()==null || filter.to()==null || filter.from().getYear()<1 || filter.to().getYear()>9999 ||
                    filter.to().isBefore(filter.from()) || ChronoUnit.DAYS.between(filter.from(),filter.to())>=366)
                throw IdentityFailure.validation("Informe intervalo de datas inclusivo de até 366 dias.");
            from=filter.from().atStartOfDay(zone).toInstant();
            toExclusive=filter.to().plusDays(1).atStartOfDay(zone).toInstant();
        } else if(filter.from()!=null || filter.to()!=null)throw IdentityFailure.validation("Relatório de estoque é corrente e não aceita intervalo de datas.");

        // Todas as linhas são buscadas antes da geração. Falha em excesso, sem truncamento silencioso.
        var rows=repository.rows(tenant,kind,filter,today,from,toExclusive,zone,ReportLimits.MAX_ROWS+1);
        if(rows.size()>ReportLimits.MAX_ROWS)throw ReportLimits.limit("Relatório excede 1000 linhas. Reduza o intervalo ou filtre por categoria/local.");
        Map<UUID,Photo> images=new HashMap<>();
        if(kind.photos && format==Format.pdf){
            var refs=new LinkedHashMap<UUID,ImageRef>();
            for(Row row:rows)if(row.image()!=null)refs.putIfAbsent(row.productId(),row.image());
            if(refs.size()>ReportLimits.MAX_PHOTOS)throw ReportLimits.limit("Relatório excede 100 fotos distintas. Reduza os filtros.");
            // A referência e o volume ficam estáveis enquanto a trava de leitura estiver ativa.
            for(var entry:refs.entrySet()){
                ReportLimits.deadline(started);
                try{
                    var content=photos.read(tenant,entry.getValue());
                    images.put(entry.getKey(),new Photo(thumbnails.jpeg(content.bytes()),false));
                }catch(IdentityFailure | java.io.IOException e){
                    images.put(entry.getKey(),new Photo(null,true)); // PDF identifica foto indisponível; os demais dados permanecem.
                }
            }
        }
        ReportLimits.deadline(started);
        return new Snapshot(kind,company,zone,now,filter,location,category,List.copyOf(rows),Map.copyOf(images));
    }
}
