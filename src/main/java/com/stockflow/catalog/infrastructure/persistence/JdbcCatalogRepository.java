package com.stockflow.catalog.infrastructure.persistence;

import com.stockflow.catalog.application.CatalogRepository;
import com.stockflow.catalog.domain.CatalogData.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.core.type.TypeReference;
import java.util.*;

/** SQL parametrizado, com filtro de empresa inclusive nas relações e buscas. */
@Repository
public class JdbcCatalogRepository implements CatalogRepository {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final ObjectMapper json;
    public JdbcCatalogRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc=jdbc; this.named=new NamedParameterJdbcTemplate(jdbc); this.json=json;
    }

    private <T> Optional<T> one(String sql, RowMapper<T> mapper, Object... args) {
        return jdbc.query(sql,mapper,args).stream().findFirst();
    }
    private long count(String sql, Object... args) { return jdbc.queryForObject(sql,Long.class,args); }
    private static long offset(int page,int size) { return (long)page*size; }
    private static final RowMapper<Category> CATEGORY=(r,n)->new Category(r.getObject("id",UUID.class),r.getString("name"),r.getBoolean("active"));
    private static final RowMapper<Supplier> SUPPLIER=(r,n)->new Supplier(r.getObject("id",UUID.class),r.getString("name"),r.getString("contact"),r.getBoolean("active"));
    private final RowMapper<Variant> VARIANT=(r,n)->new Variant(r.getObject("id",UUID.class),r.getObject("product_id",UUID.class),
            r.getString("sku"),r.getString("barcode"),r.getString("base_unit"),r.getBoolean("fractional_allowed"),
            jsonMap(r.getString("attributes")),r.getBoolean("active"));
    private Map<String,String> jsonMap(String value) { return json.readValue(value,new TypeReference<Map<String,String>>(){}); }
    private static final String PRODUCT_SELECT="""
            SELECT p.*, EXISTS(SELECT 1 FROM product_images i WHERE i.tenant_id=p.tenant_id AND i.product_id=p.id) AS image_available
            FROM products p
            """;
    private static final RowMapper<Product> PRODUCT=(r,n)->new Product(r.getObject("id",UUID.class),r.getString("name"),
            r.getString("description"),r.getObject("category_id",UUID.class),r.getBoolean("stock_managed"),
            TrackingMode.valueOf(r.getString("tracking_mode")),r.getBoolean("active"),r.getBoolean("image_available"),List.of());

    @Override public boolean lockTenant(UUID tenant,boolean write) {
        // Ordem de lock igual à identidade: mudanças de papel e escrituras de catálogo não correm em paralelo.
        return one("SELECT id FROM tenants WHERE id=? AND active "+(write?"FOR UPDATE":"FOR SHARE"),
                (r,n)->r.getObject(1,UUID.class),tenant).isPresent();
    }
    @Override public Optional<Category> category(UUID t,UUID id) {
        return one("SELECT * FROM categories WHERE tenant_id=? AND id=?",CATEGORY,t,id);
    }
    @Override public Page<Category> categories(UUID t,int p,int s) {
        return new Page<>(jdbc.query("SELECT * FROM categories WHERE tenant_id=? ORDER BY lower(name),id LIMIT ? OFFSET ?",CATEGORY,t,s,offset(p,s)),
                p,s,count("SELECT count(*) FROM categories WHERE tenant_id=?",t));
    }
    @Override public void insertCategory(UUID t,Category c) {
        jdbc.update("INSERT INTO categories(id,tenant_id,name,active) VALUES (?,?,?,?)",c.id(),t,c.name(),c.active());
    }
    @Override public void updateCategory(UUID t,Category c) {
        jdbc.update("UPDATE categories SET name=?,active=? WHERE tenant_id=? AND id=?",c.name(),c.active(),t,c.id());
    }
    @Override public boolean categoryNameExists(UUID t,String name,UUID except) {
        return count("SELECT count(*) FROM categories WHERE tenant_id=? AND lower(name)=lower(?) AND id IS DISTINCT FROM ?",t,name,except)>0;
    }
    @Override public boolean activeProductsInCategory(UUID t,UUID id) {
        return count("SELECT count(*) FROM products WHERE tenant_id=? AND category_id=? AND active",t,id)>0;
    }
    @Override public Optional<Supplier> supplier(UUID t,UUID id) {
        return one("SELECT * FROM suppliers WHERE tenant_id=? AND id=?",SUPPLIER,t,id);
    }
    @Override public Page<Supplier> suppliers(UUID t,int p,int s) {
        return new Page<>(jdbc.query("SELECT * FROM suppliers WHERE tenant_id=? ORDER BY lower(name),id LIMIT ? OFFSET ?",SUPPLIER,t,s,offset(p,s)),
                p,s,count("SELECT count(*) FROM suppliers WHERE tenant_id=?",t));
    }
    @Override public void insertSupplier(UUID t,Supplier s) {
        jdbc.update("INSERT INTO suppliers(id,tenant_id,name,contact,active) VALUES (?,?,?,?,?)",s.id(),t,s.name(),s.contact(),s.active());
    }
    @Override public void updateSupplier(UUID t,Supplier s) {
        jdbc.update("UPDATE suppliers SET name=?,contact=?,active=? WHERE tenant_id=? AND id=?",s.name(),s.contact(),s.active(),t,s.id());
    }

    // Consulta de detalhe/lote de produtos carrega variantes em uma única consulta adicional, sem N+1.
    private List<Product> withVariants(UUID t,List<Product> products) {
        if(products.isEmpty()) return products;
        var ids=products.stream().map(Product::id).toList();
        var rows=named.query("SELECT * FROM variants WHERE tenant_id=:tenant AND product_id IN (:ids) ORDER BY lower(sku),id",
                Map.of("tenant",t,"ids",ids),VARIANT);
        Map<UUID,List<Variant>> byProduct=new HashMap<>();
        rows.forEach(v->byProduct.computeIfAbsent(v.productId(),key->new ArrayList<>()).add(v));
        return products.stream().map(p->new Product(p.id(),p.name(),p.description(),p.categoryId(),p.stockManaged(),
                p.trackingMode(),p.active(),p.imageAvailable(),List.copyOf(byProduct.getOrDefault(p.id(),List.of())))).toList();
    }
    @Override public Optional<Product> product(UUID t,UUID id) {
        return withVariants(t,jdbc.query(PRODUCT_SELECT+" WHERE p.tenant_id=? AND p.id=?",PRODUCT,t,id)).stream().findFirst();
    }
    @Override public Page<Product> products(UUID t,String q,String sku,String barcode,int p,int s) {
        var where=new StringBuilder(" WHERE p.tenant_id=?");
        var args=new ArrayList<Object>(); args.add(t);
        // Busca textual literal: % e _ não viram curingas. SKU/barcode filtram a mesma variante.
        if(q!=null) {
            where.append(" AND (strpos(lower(p.name),lower(?))>0 OR strpos(lower(coalesce(p.description,'')),lower(?))>0 OR EXISTS (SELECT 1 FROM variants v WHERE v.tenant_id=p.tenant_id AND v.product_id=p.id AND (strpos(lower(v.sku),lower(?))>0 OR strpos(coalesce(v.barcode,''),?)>0)))");
            args.add(q);args.add(q);args.add(q);args.add(q);
        }
        if(sku!=null || barcode!=null) {
            where.append(" AND EXISTS (SELECT 1 FROM variants v WHERE v.tenant_id=p.tenant_id AND v.product_id=p.id");
            if(sku!=null){where.append(" AND lower(v.sku)=lower(?)");args.add(sku);}
            if(barcode!=null){where.append(" AND v.barcode=?");args.add(barcode);}
            where.append(")");
        }
        long total=count("SELECT count(*) FROM products p"+where,args.toArray());
        args.add(s);args.add(offset(p,s));
        return new Page<>(withVariants(t,jdbc.query(PRODUCT_SELECT+where+" ORDER BY lower(p.name),p.id LIMIT ? OFFSET ?",PRODUCT,args.toArray())),p,s,total);
    }
    @Override public void insertProduct(UUID t,Product p) {
        jdbc.update("INSERT INTO products(id,tenant_id,name,description,category_id,stock_managed,tracking_mode,active) VALUES (?,?,?,?,?,?,?,?)",
                p.id(),t,p.name(),p.description(),p.categoryId(),p.stockManaged(),p.trackingMode().name(),p.active());
    }
    @Override public void updateProduct(UUID t,Product p) {
        jdbc.update("UPDATE products SET name=?,description=?,category_id=?,stock_managed=?,tracking_mode=?,active=? WHERE tenant_id=? AND id=?",
                p.name(),p.description(),p.categoryId(),p.stockManaged(),p.trackingMode().name(),p.active(),t,p.id());
    }
    @Override public Optional<Variant> variant(UUID t,UUID id) {
        return one("SELECT * FROM variants WHERE tenant_id=? AND id=?",VARIANT,t,id);
    }
    @Override public Page<Variant> variants(UUID t,UUID p,int page,int size) {
        return new Page<>(jdbc.query("SELECT * FROM variants WHERE tenant_id=? AND product_id=? ORDER BY lower(sku),id LIMIT ? OFFSET ?",VARIANT,t,p,size,offset(page,size)),
                page,size,count("SELECT count(*) FROM variants WHERE tenant_id=? AND product_id=?",t,p));
    }
    @Override public void insertVariant(UUID t,Variant v) {
        jdbc.update("INSERT INTO variants(id,tenant_id,product_id,sku,barcode,base_unit,fractional_allowed,attributes,active) VALUES (?,?,?,?,?,?,?,CAST(? AS jsonb),?)",
                v.id(),t,v.productId(),v.sku(),v.barcode(),v.baseUnit(),v.fractionalAllowed(),json.writeValueAsString(v.attributes()),v.active());
    }
    @Override public void updateVariant(UUID t,Variant v) {
        jdbc.update("UPDATE variants SET sku=?,barcode=?,base_unit=?,fractional_allowed=?,attributes=CAST(? AS jsonb),active=? WHERE tenant_id=? AND id=?",
                v.sku(),v.barcode(),v.baseUnit(),v.fractionalAllowed(),json.writeValueAsString(v.attributes()),v.active(),t,v.id());
    }
    @Override public boolean skuExists(UUID t,String sku,UUID except) {
        return count("SELECT count(*) FROM variants WHERE tenant_id=? AND lower(sku)=lower(?) AND id IS DISTINCT FROM ?",t,sku,except)>0;
    }
    // A trava de tenant já foi adquirida no caso de uso; checagens não competem com movimentações.
    @Override public boolean productHasBatches(UUID t,UUID p) {
        return count("SELECT count(*) FROM batches b JOIN variants v ON v.tenant_id=b.tenant_id AND v.id=b.variant_id WHERE b.tenant_id=? AND v.product_id=?",t,p)>0;
    }
    private boolean productStock(UUID t,UUID p,boolean positiveOnly) {
        return count("SELECT count(*) FROM stock_positions s JOIN variants v ON v.tenant_id=s.tenant_id AND v.id=s.variant_id WHERE s.tenant_id=? AND v.product_id=?"+(positiveOnly?" AND s.quantity>0":""),t,p)>0 ||
                count("SELECT count(*) FROM minimum_stock_policies m JOIN variants v ON v.tenant_id=m.tenant_id AND v.id=m.variant_id WHERE m.tenant_id=? AND v.product_id=? AND m.minimum_quantity>0",t,p)>0 ||
                count("SELECT count(*) FROM "+(positiveOnly?"latest_inspections":"inspections")+" i JOIN variants v ON v.tenant_id=i.tenant_id AND v.id=i.variant_id WHERE i.tenant_id=? AND v.product_id=?"+(positiveOnly?" AND i.observed_quantity>0":""),t,p)>0;
    }
    @Override public boolean productHasStockHistoryOrPolicy(UUID t,UUID p) {return productStock(t,p,false);}
    @Override public boolean productHasPositiveStockOrPolicy(UUID t,UUID p) {return productStock(t,p,true);}
    private boolean variantStock(UUID t,UUID v,boolean positiveOnly) {
        return count("SELECT count(*) FROM stock_positions WHERE tenant_id=? AND variant_id=?"+(positiveOnly?" AND quantity>0":""),t,v)>0 ||
                count("SELECT count(*) FROM minimum_stock_policies WHERE tenant_id=? AND variant_id=? AND minimum_quantity>0",t,v)>0 ||
                count("SELECT count(*) FROM "+(positiveOnly?"latest_inspections":"inspections")+" WHERE tenant_id=? AND variant_id=?"+(positiveOnly?" AND observed_quantity>0":""),t,v)>0;
    }
    @Override public boolean variantHasStockHistoryOrPolicy(UUID t,UUID v) {return variantStock(t,v,false);}
    @Override public boolean variantHasPositiveStockOrPolicy(UUID t,UUID v) {return variantStock(t,v,true);}
    @Override public Optional<ImageRef> image(UUID t,UUID p) {
        return one("SELECT * FROM product_images WHERE tenant_id=? AND product_id=?",(r,n)->new ImageRef(r.getObject("id",UUID.class),
                r.getObject("product_id",UUID.class),r.getObject("object_key",UUID.class),r.getString("mime_type"),r.getInt("size_bytes"),r.getString("checksum")),t,p);
    }
    @Override public void putImage(UUID t,ImageRef i) {
        jdbc.update("""
                INSERT INTO product_images(id,tenant_id,product_id,object_key,mime_type,size_bytes,checksum) VALUES (?,?,?,?,?,?,?)
                ON CONFLICT (tenant_id,product_id) DO UPDATE SET id=excluded.id,object_key=excluded.object_key,
                mime_type=excluded.mime_type,size_bytes=excluded.size_bytes,checksum=excluded.checksum,created_at=now()
                """,i.id(),t,i.productId(),i.objectKey(),i.mimeType(),i.sizeBytes(),i.checksum());
    }
    @Override public void deleteImage(UUID t,UUID p) {
        jdbc.update("DELETE FROM product_images WHERE tenant_id=? AND product_id=?",t,p);
    }
    @Override public void audit(UUID t,UUID actor,String action,String resource,UUID id,String requestId) {
        // Não gravar o conteúdo da foto nem dados pessoais de fornecedores na auditoria.
        jdbc.update("INSERT INTO audit_events(id,tenant_id,actor_type,actor_id,action,resource_type,resource_id,request_id,occurred_at) VALUES (?,?,'USER',?,?,?,?,?,now())",
                UUID.randomUUID(),t,actor,action,resource,id,requestId);
    }
}
