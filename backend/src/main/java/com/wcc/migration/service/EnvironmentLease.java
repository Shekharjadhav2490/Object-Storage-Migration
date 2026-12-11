package com.wcc.migration.service;

import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** One process at a time on a shared local Windows coordinator file. */
final class EnvironmentLease {
    private final FileChannel channel;
    private final FileLock lock;
    private EnvironmentLease(FileChannel channel,FileLock lock){this.channel=channel;this.lock=lock;}
    static EnvironmentLease acquire(String file,String environment){
        if(file.isBlank()||!Path.of(file).isAbsolute())throw new IllegalArgumentException("Absolute coordinator path required");
        FileChannel ch=null;
        try{
            ch=FileChannel.open(Path.of(file),StandardOpenOption.CREATE,StandardOpenOption.READ,StandardOpenOption.WRITE);
            FileLock lock=ch.tryLock();
            if(lock==null)throw new IllegalStateException("Another migration environment is active");
            if(ch.size()>32)throw new IllegalStateException("Invalid coordinator marker");
            ByteBuffer data=ByteBuffer.allocate(32);
            while(data.hasRemaining()&&ch.read(data)>0){}
            data.flip();
            String previous=StandardCharsets.UTF_8.decode(data).toString();
            if(!previous.isEmpty()&&!previous.equals(environment))throw new IllegalStateException("Previous environment requires recovery or clean shutdown");
            ch.position(0);
            ByteBuffer marker=StandardCharsets.UTF_8.encode(environment);
            while(marker.hasRemaining())ch.write(marker);
            ch.truncate(environment.length());ch.force(true);
            return new EnvironmentLease(ch,lock);
        }catch(Exception ex){
            if(ch!=null)try{ch.close();}catch(Exception ignored){}
            throw new IllegalStateException("Cannot acquire environment coordinator",ex);
        }
    }
    void close(boolean safe){
        try{if(safe){channel.truncate(0);channel.force(true);}}
        catch(Exception ex){throw new IllegalStateException("Cannot clear coordinator",ex);}
        finally{try{lock.release();}catch(Exception ignored){}try{channel.close();}catch(Exception ignored){}}
    }
}
