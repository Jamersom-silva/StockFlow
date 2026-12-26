package com.stockflow.catalog.application;

import com.stockflow.catalog.domain.CatalogData.*;
import com.stockflow.identity.application.IdentityFailure;
import com.stockflow.identity.application.IdentityService;
import com.stockflow.identity.domain.IdentityPrincipal;
import com.stockflow.identity.domain.Role;
import com.stockflow.integration.application.ApiKeyService;
import com.stockflow.integration.domain.IntegrationData.Principal;
import com.stockflow.shared.domain.RequestActor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.*;

/** Casos de uso de catálogo; todas as escritas e respectivas auditorias são transacionais. */
@Service
@Transactional
public class CatalogService {
    public static final int MAX_VARIANTS=50;
    private final CatalogRepository repo;
    private final IdentityService identities;
    private final PhotoStorage photos;
    private final ApiKeyService keys;

    public CatalogService(CatalogRepository repo,IdentityService identities,PhotoStorage photos,ApiKeyService keys) {
        this.repo=repo;this.identities=identities;this.photos=photos;this.keys=keys;
    }

    // A travagem coincide com a identidade; revalida papel/versão após aguardar o lock.
    private UUID authorize(IdentityPrincipal actor,boolean write) {
        var tenant=actor.companyId();
        if(!repo.lockTenant(tenant,write)) throw IdentityFailure.invalidCredential();
        var current=identities.current(tenant,actor.userId());
        if(current.authVersion()!=actor.authVersion()) throw IdentityFailure.invalidCredential();
        if(write && current.role()!=Role.OWNER && current.role()!=Role.MANAGER) throw IdentityFailure.forbidden();
        return tenant;
    }
    private UUID authorizeRead(RequestActor actor) {
        if(actor instanceof Principal integration){keys.require(integration,"catalog:read",false);return integration.companyId();}
        if(actor instanceof IdentityPrincipal user)return authorize(user,false);
        throw IdentityFailure.invalidCredential();
    }
    private static String required(String value,int max,String label) {
        if(value==null || value.isBlank() || value.length()>max) throw IdentityFailure.validation(label+" inválido.");
        return value.strip();
    }
    private static String optional(String value,int max,String label) {
        return value==null?null:required(value,max,label);
    }
    private static String description(String value) {
        if(value!=null && value.length()>2000) throw IdentityFailure.validation("Descrição inválida.");
        return value;
    }
    private static Map<String,String> attributes(Map<String,String> source) {
        if(source==null) return Map.of();
        if(source.size()>20) throw IdentityFailure.validation("Use até 20 atributos por variante.");
        var result=new LinkedHashMap<String,String>();
        source.forEach((k,v)->{
            String key=required(k,80,"Nome de atributo");
            if(v==null || v.length()>128 || result.containsKey(key)) throw IdentityFailure.validation("Atributo inválido.");
            result.put(key,v);
        });
        return Map.copyOf(result);
    }
    private static void page(int p,int s) {
        if(p<0 || s<1 || s>100) throw IdentityFailure.validation("Paginação inválida.");
    }
    private Category category(UUID t,UUID id) { return repo.category(t,id).orElseThrow(IdentityFailure::notFound); }
    private Supplier supplier(UUID t,UUID id) { return repo.supplier(t,id).orElseThrow(IdentityFailure::notFound); }
    private Product product(UUID t,UUID id) { return repo.product(t,id).orElseThrow(IdentityFailure::notFound); }
    private Variant variant(UUID t,UUID id) { return repo.variant(t,id).orElseThrow(IdentityFailure::notFound); }
    private void activeCategory(UUID t,UUID id) {
        if(id!=null && !category(t,id).active()) throw IdentityFailure.conflict("CATEGORY_ARCHIVED","Categoria arquivada.");
    }
    private static void requireActive(Product p) {
        if(!p.active()) throw IdentityFailure.conflict("PRODUCT_ARCHIVED","Produto arquivado.");
    }
    private void audit(IdentityPrincipal actor,String action,String resource,UUID id,String request) {
        repo.audit(actor.companyId(),actor.userId(),action,resource,id,request);
    }

    // Categorias: nome único e arquivamento sem romper produtos ativos.
    public Page<Category> categories(RequestActor actor,int p,int s) {
        var t=authorizeRead(actor);page(p,s);return repo.categories(t,p,s);
    }
    public Category createCategory(IdentityPrincipal actor,String name,String request) {
        var t=authorize(actor,true);name=required(name,160,"Nome");
        if(repo.categoryNameExists(t,name,null)) throw IdentityFailure.conflict("CATEGORY_NAME_EXISTS","Nome de categoria já cadastrado.");
        var c=new Category(UUID.randomUUID(),name,true);repo.insertCategory(t,c);audit(actor,"CATEGORY_CREATED","CATEGORY",c.id(),request);return c;
    }
    public Category patchCategory(IdentityPrincipal actor,UUID id,CategoryPatch patch,String request) {
        var t=authorize(actor,true);var old=category(t,id);
        var c=new Category(id,required(patch.name().or(old.name()),160,"Nome"),patch.active().or(old.active()));
        if(repo.categoryNameExists(t,c.name(),id)) throw IdentityFailure.conflict("CATEGORY_NAME_EXISTS","Nome de categoria já cadastrado.");
        if(!c.active() && repo.activeProductsInCategory(t,id)) throw IdentityFailure.conflict("CATEGORY_IN_USE","Categoria possui produtos ativos.");
        repo.updateCategory(t,c);audit(actor,"CATEGORY_UPDATED","CATEGORY",id,request);return c;
    }

    // Fornecedores ficam disponíveis para vínculo de lote na etapa de estoque/validade.
    public Page<Supplier> suppliers(IdentityPrincipal actor,int p,int s) {
        var t=authorize(actor,false);page(p,s);return repo.suppliers(t,p,s);
    }
    public Supplier createSupplier(IdentityPrincipal actor,String name,String contact,String request) {
        var t=authorize(actor,true);var v=new Supplier(UUID.randomUUID(),required(name,160,"Nome"),optional(contact,300,"Contato"),true);
        repo.insertSupplier(t,v);audit(actor,"SUPPLIER_CREATED","SUPPLIER",v.id(),request);return v;
    }
    public Supplier patchSupplier(IdentityPrincipal actor,UUID id,SupplierPatch patch,String request) {
        var t=authorize(actor,true);var old=supplier(t,id);
        var v=new Supplier(id,required(patch.name().or(old.name()),160,"Nome"),optional(patch.contact().or(old.contact()),300,"Contato"),patch.active().or(old.active()));
        repo.updateSupplier(t,v);audit(actor,"SUPPLIER_UPDATED","SUPPLIER",id,request);return v;
    }

    // Produto e primeira variante são criados atomicamente; nenhum saldo é cadastrado nesta API.
    public Page<Product> products(RequestActor actor,String q,String sku,String barcode,int p,int s) {
        var t=authorizeRead(actor);page(p,s);
        return repo.products(t,optional(q,255,"Busca"),optional(sku,255,"SKU"),optional(barcode,255,"Código de barras"),p,s);
    }
    public Product product(RequestActor actor,UUID id) { return product(authorizeRead(actor),id); }
    private Variant newVariant(UUID t,UUID p,VariantInput in) {
        if(in==null) throw IdentityFailure.validation("Variante inicial obrigatória.");
        String sku=required(in.sku(),80,"SKU");
        if(repo.skuExists(t,sku,null)) throw IdentityFailure.conflict("SKU_EXISTS","SKU já cadastrado.");
        return new Variant(UUID.randomUUID(),p,sku,optional(in.barcode(),80,"Código de barras"),
                required(in.baseUnit(),24,"Unidade base"),in.fractionalAllowed(),attributes(in.attributes()),true);
    }
    public Product createProduct(IdentityPrincipal actor,ProductInput in,String request) {
        var t=authorize(actor,true);activeCategory(t,in.categoryId());
        if(in.trackingMode()==null) throw IdentityFailure.validation("Modo de rastreio obrigatório.");
        UUID id=UUID.randomUUID();var first=newVariant(t,id,in.initialVariant());
        var p=new Product(id,required(in.name(),160,"Nome"),description(in.description()),in.categoryId(),
                in.stockManaged(),in.trackingMode(),true,false,List.of(first));
        repo.insertProduct(t,p);repo.insertVariant(t,first);
        audit(actor,"PRODUCT_CREATED","PRODUCT",p.id(),request);
        audit(actor,"VARIANT_CREATED","VARIANT",first.id(),request);return p;
    }
    public Product patchProduct(IdentityPrincipal actor,UUID id,ProductPatch patch,String request) {
        var t=authorize(actor,true);var old=product(t,id);
        var p=new Product(id,required(patch.name().or(old.name()),160,"Nome"),description(patch.description().or(old.description())),
                patch.categoryId().or(old.categoryId()),patch.stockManaged().or(old.stockManaged()),patch.trackingMode().or(old.trackingMode()),
                patch.active().or(old.active()),old.imageAvailable(),old.variants());
        if(p.active() || patch.categoryId().present()) activeCategory(t,p.categoryId());
        if(p.active() && p.variants().stream().noneMatch(Variant::active)) throw IdentityFailure.conflict("LAST_VARIANT","Produto ativo exige variante ativa.");
        // Não permitir que uma alteração de catálogo reinterprete posições, lotes ou políticas existentes.
        if((p.stockManaged()!=old.stockManaged() || p.trackingMode()!=old.trackingMode()) && repo.productHasStockHistoryOrPolicy(t,id) ||
                p.trackingMode()!=old.trackingMode() && repo.productHasBatches(t,id))
            throw IdentityFailure.conflict("PRODUCT_STOCK_HISTORY","Configuração de estoque/rastreio protegida por histórico, lote ou política.");
        if(old.active() && !p.active() && repo.productHasPositiveStockOrPolicy(t,id))
            throw IdentityFailure.conflict("PRODUCT_IN_USE","Produto possui saldo ou política de estoque mínimo.");
        repo.updateProduct(t,p);audit(actor,"PRODUCT_UPDATED","PRODUCT",id,request);return p;
    }

    public Page<Variant> variants(RequestActor actor,UUID product,int p,int s) {
        var t=authorizeRead(actor);page(p,s);product(t,product);return repo.variants(t,product,p,s);
    }
    public Variant variant(RequestActor actor,UUID id) { return variant(authorizeRead(actor),id); }
    public Variant createVariant(IdentityPrincipal actor,UUID id,VariantInput input,String request) {
        var t=authorize(actor,true);var p=product(t,id);requireActive(p);
        if(p.variants().size()>=MAX_VARIANTS) throw IdentityFailure.conflict("VARIANT_LIMIT","Limite de variantes por produto atingido.");
        var v=newVariant(t,id,input);repo.insertVariant(t,v);audit(actor,"VARIANT_CREATED","VARIANT",v.id(),request);return v;
    }
    public Variant patchVariant(IdentityPrincipal actor,UUID id,VariantPatch patch,String request) {
        var t=authorize(actor,true);var old=variant(t,id);var parent=product(t,old.productId());
        var v=new Variant(id,old.productId(),required(patch.sku().or(old.sku()),80,"SKU"),
                optional(patch.barcode().or(old.barcode()),80,"Código de barras"),required(patch.baseUnit().or(old.baseUnit()),24,"Unidade base"),
                patch.fractionalAllowed().or(old.fractionalAllowed()),attributes(patch.attributes().or(old.attributes())),patch.active().or(old.active()));
        if(repo.skuExists(t,v.sku(),id)) throw IdentityFailure.conflict("SKU_EXISTS","SKU já cadastrado.");
        if(v.active() && !old.active()) requireActive(parent);
        if(parent.active() && !v.active() && parent.variants().stream().noneMatch(other->other.active() && !other.id().equals(id)))
            throw IdentityFailure.conflict("LAST_VARIANT","Produto ativo exige variante ativa.");
        // SKU, unidade e fração ficam estáveis depois do primeiro movimento ou política positiva.
        if((!v.sku().equals(old.sku()) || !v.baseUnit().equals(old.baseUnit()) || v.fractionalAllowed()!=old.fractionalAllowed()) &&
                repo.variantHasStockHistoryOrPolicy(t,id))
            throw IdentityFailure.conflict("VARIANT_STOCK_HISTORY","SKU, unidade ou fração protegidos por histórico ou política.");
        if(old.active() && !v.active() && repo.variantHasPositiveStockOrPolicy(t,id))
            throw IdentityFailure.conflict("VARIANT_IN_USE","Variante possui saldo ou política de estoque mínimo.");
        repo.updateVariant(t,v);audit(actor,"VARIANT_UPDATED","VARIANT",id,request);return v;
    }

    // A foto nova é imutável e publicada antes da referência; rollback remove a nova, commit remove a anterior.
    public void putImage(IdentityPrincipal actor,UUID id,ImageContent content,String request) {
        var t=authorize(actor,true);requireActive(product(t,id));
        var old=repo.image(t,id).orElse(null);var next=photos.save(t,id,content);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if(status==STATUS_COMMITTED && old!=null) photos.remove(t,old);
                if(status==STATUS_ROLLED_BACK) photos.remove(t,next);
                // Estado de commit desconhecido: preservar o arquivo para reconciliação, nunca apagar às cegas.
            }
        });
        repo.putImage(t,next);audit(actor,"PRODUCT_IMAGE_UPDATED","PRODUCT",id,request);
    }
    public ImageContent image(RequestActor actor,UUID id) {
        var t=authorizeRead(actor);product(t,id);
        // O lock compartilhado protege a leitura contra substituição/remoção concorrente da referência.
        return photos.read(t,repo.image(t,id).orElseThrow(IdentityFailure::notFound));
    }
    public void deleteImage(IdentityPrincipal actor,UUID id,String request) {
        var t=authorize(actor,true);product(t,id);
        var old=repo.image(t,id).orElse(null);
        if(old==null) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { photos.remove(t,old); }
        });
        repo.deleteImage(t,id);audit(actor,"PRODUCT_IMAGE_DELETED","PRODUCT",id,request);
    }
}
