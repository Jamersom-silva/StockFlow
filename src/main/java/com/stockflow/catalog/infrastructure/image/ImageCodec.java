package com.stockflow.catalog.infrastructure.image;

import com.stockflow.catalog.domain.CatalogData.ImageContent;
import com.stockflow.identity.application.IdentityFailure;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.Locale;
import java.util.concurrent.Semaphore;

/** Decodifica somente JPEG/PNG, limita o trabalho e grava pixels novos sem metadados originais. */
@Component
public class ImageCodec {
    public static final int MAX_BYTES=5*1024*1024;
    private static final long MAX_PIXELS=16_000_000;
    private static final int MAX_SIDE=2048;
    private final Semaphore slot=new Semaphore(1);

    public ImageContent sanitize(InputStream source) {
        // Uma decodificação por instância evita multiplicar o consumo de memória de imagens grandes.
        if(!slot.tryAcquire()) throw new IdentityFailure(429,"RATE_LIMITED","Processamento de imagem ocupado. Tente novamente.");
        try {
            byte[] bytes=source.readNBytes(MAX_BYTES+1);
            if(bytes.length>MAX_BYTES) throw tooLarge();
            try(var input=new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var candidates=ImageIO.getImageReaders(input);
                if(!candidates.hasNext()) throw unsupported();
                var reader=candidates.next();
                try {
                    String format=reader.getFormatName().toLowerCase(Locale.ROOT);
                    boolean jpeg=format.equals("jpeg") || format.equals("jpg");
                    if(!jpeg && !format.equals("png")) throw unsupported();
                    // Verifica as dimensões antes de decodificar. Não confiar em extensão ou Content-Type do cliente.
                    reader.setInput(input,true,true);
                    int w=reader.getWidth(0),h=reader.getHeight(0);
                    if(w<=0 || h<=0) throw invalid();
                    if((long)w*h>MAX_PIXELS) throw tooLarge();
                    int sample=Math.max(1,(int)(((long)Math.max(w,h)+MAX_SIDE-1)/MAX_SIDE));
                    var param=reader.getDefaultReadParam();param.setSourceSubsampling(sample,sample,0,0);
                    var decoded=reader.read(0,param);
                    if(decoded==null) throw invalid();
                    // Reencodar pixels em uma imagem nova, descartando EXIF, comentários, perfis e dados anexados.
                    var clean=new BufferedImage(decoded.getWidth(),decoded.getHeight(),jpeg?BufferedImage.TYPE_INT_RGB:BufferedImage.TYPE_INT_ARGB);
                    Graphics2D graphics=clean.createGraphics();
                    try { graphics.drawImage(decoded,0,0,null); }
                    finally { graphics.dispose(); decoded.flush(); }
                    var output=new ByteArrayOutputStream();
                    try {
                        if(!ImageIO.write(clean,jpeg?"jpeg":"png",output)) throw invalid();
                    } finally { clean.flush(); }
                    if(output.size()>MAX_BYTES) throw tooLarge();
                    return new ImageContent(jpeg?"image/jpeg":"image/png",output.toByteArray());
                } finally { reader.dispose(); }
            }
        } catch(IdentityFailure ex) { throw ex; }
        catch(IOException | RuntimeException ex) { throw invalid(); }
        finally { slot.release(); }
    }
    private static IdentityFailure unsupported() { return new IdentityFailure(415,"UNSUPPORTED_MEDIA_TYPE","Envie uma imagem JPEG ou PNG."); }
    private static IdentityFailure invalid() { return IdentityFailure.validation("Imagem inválida ou corrompida."); }
    private static IdentityFailure tooLarge() { return new IdentityFailure(413,"PAYLOAD_TOO_LARGE","Imagem excede o limite de tamanho ou dimensões."); }
}
