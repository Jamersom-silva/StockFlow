package com.stockflow.reporting.application;

import org.springframework.stereotype.Component;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;

/** Somente bytes de foto já autorizada e validada no catálogo; thumbnails leves, sem metadados. */
@Component
public class ReportThumbnails {
    private static final int SIDE=160;
    public byte[] jpeg(byte[] bytes)throws IOException{
        try(var input=new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))){
            var readers=ImageIO.getImageReaders(input);
            if(!readers.hasNext())throw new IOException("Foto inválida");
            var reader=readers.next();
            try{
                reader.setInput(input,true,true);
                int w=reader.getWidth(0),h=reader.getHeight(0);
                if(w<1 || h<1 || (long)w*h>16_000_000)throw new IOException("Dimensão inválida");
                int stride=Math.max(1,Math.max(w,h)/SIDE);
                var param=reader.getDefaultReadParam();param.setSourceSubsampling(stride,stride,0,0);
                var decoded=reader.read(0,param);
                if(decoded==null)throw new IOException("Foto inválida");
                double scale=Math.min(1.0,(double)SIDE/Math.max(decoded.getWidth(),decoded.getHeight()));
                var thumb=new BufferedImage(Math.max(1,(int)Math.round(decoded.getWidth()*scale)),
                        Math.max(1,(int)Math.round(decoded.getHeight()*scale)),BufferedImage.TYPE_INT_RGB);
                var g=thumb.createGraphics();
                try{
                    g.setColor(Color.WHITE);g.fillRect(0,0,thumb.getWidth(),thumb.getHeight());
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g.drawImage(decoded,0,0,thumb.getWidth(),thumb.getHeight(),null);
                }finally{g.dispose();decoded.flush();}
                try(var out=new ByteArrayOutputStream()){
                    if(!ImageIO.write(thumb,"jpeg",out))throw new IOException("JPEG indisponível");
                    return out.toByteArray();
                }finally{thumb.flush();}
            }finally{reader.dispose();}
        }
    }
}
