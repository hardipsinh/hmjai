package com.hmjai.admin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

record ModelIdentity(String version,String fingerprint,Path path,long size,FileTime modified) {
    static ModelIdentity read(String model,Instant deadline) throws IOException {
        Path path=Path.of(model);
        var before=Files.readAttributes(path,BasicFileAttributes.class);
        MessageDigest hash;
        try { hash=MessageDigest.getInstance("SHA-256"); }
        catch(NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        try(var input=Files.newInputStream(path)) {
            byte[] buffer=new byte[1_048_576];
            for(int count;(count=input.read(buffer))!=-1;) {
                if(Thread.currentThread().isInterrupted() || !Instant.now().isBefore(deadline)) throw new IOException("Model fingerprint deadline exceeded");
                hash.update(buffer,0,count);
            }
        }
        String name=path.getFileName().toString();
        var identity=new ModelIdentity(name.substring(0,name.length()-5),HexFormat.of().formatHex(hash.digest()),path,before.size(),before.lastModifiedTime());
        identity.verifyUnchanged();
        return identity;
    }
    void verifyUnchanged() throws IOException {
        var now=Files.readAttributes(path,BasicFileAttributes.class);
        if(now.size()!=size || !now.lastModifiedTime().equals(modified)) throw new IOException("Model file changed during activation; retry after download finishes");
    }
}
