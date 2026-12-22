package com.stockflow.catalog.infrastructure.image;

import com.stockflow.identity.application.IdentityFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.UUID;
import java.util.zip.CRC32;

import static org.assertj.core.api.Assertions.*;

class ImageCodecTest {
    @TempDir Path temp;
    private byte[] png() throws IOException {
        var out=new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8,8,BufferedImage.TYPE_INT_ARGB),"png",out);return out.toByteArray();
    }
    @Test
    void rewritesImageAndStoresOnlyUnderPrivateTenantPath() throws IOException {
        // Bytes anexados são descartados; a imagem continua legível e o caminho é gerado.
        var raw=new ByteArrayOutputStream();raw.write(png());raw.write("UNTRUSTED_PAYLOAD".getBytes());
        var clean=new ImageCodec().sanitize(new ByteArrayInputStream(raw.toByteArray()));
        assertThat(clean.mimeType()).isEqualTo("image/png");
        assertThat(new String(clean.bytes(),java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain("UNTRUSTED_PAYLOAD");
        var storage=new FilePhotoStorage(temp.resolve("photos").toString());
        UUID tenant=UUID.randomUUID();var ref=storage.save(tenant,UUID.randomUUID(),clean);
        assertThat(storage.read(tenant,ref).bytes()).isEqualTo(clean.bytes());
        assertThatThrownBy(()->storage.read(UUID.randomUUID(),ref)).isInstanceOf(IdentityFailure.class);
        storage.remove(tenant,ref);
        assertThatThrownBy(()->storage.read(tenant,ref)).isInstanceOf(IdentityFailure.class);
    }
    @Test
    void rejectsUnknownOversizedAndOversizedDimensionsBeforeDecode() throws IOException {
        var codec=new ImageCodec();
        assertThatThrownBy(()->codec.sanitize(new ByteArrayInputStream("<svg/>".getBytes())))
                .isInstanceOfSatisfying(IdentityFailure.class,e->assertThat(e.status()).isEqualTo(415));
        assertThatThrownBy(()->codec.sanitize(new ByteArrayInputStream(new byte[ImageCodec.MAX_BYTES+1])))
                .isInstanceOfSatisfying(IdentityFailure.class,e->assertThat(e.status()).isEqualTo(413));
        // Altera as dimensões do cabeçalho IHDR e CRC sem alocar uma imagem gigante.
        var oversized=png();var data=ByteBuffer.wrap(oversized);data.putInt(16,5000);data.putInt(20,5000);
        var crc=new CRC32();crc.update(oversized,12,17);data.putInt(29,(int)crc.getValue());
        assertThatThrownBy(()->codec.sanitize(new ByteArrayInputStream(oversized)))
                .isInstanceOfSatisfying(IdentityFailure.class,e->assertThat(e.status()).isEqualTo(413));
    }
}
