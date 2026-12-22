package com.stockflow.catalog.infrastructure.image;

import com.stockflow.catalog.application.PhotoStorage;
import com.stockflow.catalog.domain.CatalogData.*;
import com.stockflow.identity.application.IdentityFailure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/** Armazenamento fora da raiz web, por empresa, com nomes UUID e publicação atômica no mesmo volume. */
@Component
public class FilePhotoStorage implements PhotoStorage {
    private static final Logger LOG=LoggerFactory.getLogger(FilePhotoStorage.class);
    private final Path root;
    public FilePhotoStorage(@Value("${stockflow.catalog.image-directory}") String root) {
        this.root=Path.of(root).toAbsolutePath().normalize();
    }
    private Path directory(UUID tenant) { return root.resolve(tenant.toString()); }
    private Path path(UUID tenant,UUID key) { return directory(tenant).resolve(key.toString()); }
    private static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch(NoSuchAlgorithmException ex) { throw new IllegalStateException("SHA-256 not available",ex); }
    }
    private static void privateDirectory(Path directory) throws IOException {
        if(!Files.exists(directory,LinkOption.NOFOLLOW_LINKS)) {
            if(directory.getFileSystem().supportedFileAttributeViews().contains("posix"))
                Files.createDirectories(directory,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            else Files.createDirectories(directory);
        }
        if(!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid storage directory.");
        if(directory.getFileSystem().supportedFileAttributeViews().contains("posix") &&
                Files.getPosixFilePermissions(directory,LinkOption.NOFOLLOW_LINKS).stream().anyMatch(p->p.name().startsWith("GROUP_") || p.name().startsWith("OTHERS_")))
            throw new IOException("Storage directory must be private.");
    }
    @Override public ImageRef save(UUID tenant,UUID product,ImageContent content) {
        if(content.bytes().length<1 || content.bytes().length>ImageCodec.MAX_BYTES ||
                !("image/jpeg".equals(content.mimeType()) || "image/png".equals(content.mimeType())))
            throw IdentityFailure.validation("Imagem inválida.");
        UUID key=UUID.randomUUID();Path temporary=null;
        try {
            privateDirectory(root);privateDirectory(directory(tenant));
            Path dir=directory(tenant);
            temporary=dir.getFileSystem().supportedFileAttributeViews().contains("posix")
                    ?Files.createTempFile(dir,"upload-",".tmp",PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
                    :Files.createTempFile(dir,"upload-",".tmp");
            // A referência no banco só será criada após a gravação e publicação completa.
            try(var channel=FileChannel.open(temporary,StandardOpenOption.WRITE)) {
                var buffer=ByteBuffer.wrap(content.bytes());
                while(buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            Files.move(temporary,path(tenant,key),StandardCopyOption.ATOMIC_MOVE);
            return new ImageRef(UUID.randomUUID(),product,key,content.mimeType(),content.bytes().length,sha256(content.bytes()));
        } catch(IOException ex) {
            // O cliente não precisa conhecer caminhos, permissões ou detalhes do host.
            LOG.warn("Falha ao publicar foto no armazenamento privado.");
            throw new IdentityFailure(500,"IMAGE_STORAGE_FAILURE","Não foi possível armazenar a imagem.");
        } finally {
            if(temporary!=null) try { Files.deleteIfExists(temporary); } catch(IOException ex) { LOG.warn("Arquivo temporário de foto requer limpeza."); }
        }
    }
    @Override public ImageContent read(UUID tenant,ImageRef ref) {
        try {
            privateDirectory(root);privateDirectory(directory(tenant));
            try(var stream=Files.newInputStream(path(tenant,ref.objectKey()),LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes=stream.readNBytes(ImageCodec.MAX_BYTES+1);
                if(bytes.length!=ref.sizeBytes() || !sha256(bytes).equals(ref.checksum())) throw new IOException("Image integrity mismatch.");
                return new ImageContent(ref.mimeType(),bytes);
            }
        } catch(IOException ex) {
            LOG.warn("Foto referenciada ausente ou inválida; verificar armazenamento e backup.");
            throw new IdentityFailure(500,"IMAGE_STORAGE_FAILURE","Imagem indisponível no armazenamento.");
        }
    }
    @Override public void remove(UUID tenant,ImageRef ref) {
        // Após commit, falhas de remoção deixam somente órfão privado; não desfazem a transação.
        try { Files.deleteIfExists(path(tenant,ref.objectKey())); }
        catch(IOException ex) { LOG.warn("Foto não referenciada requer limpeza."); }
    }
}
