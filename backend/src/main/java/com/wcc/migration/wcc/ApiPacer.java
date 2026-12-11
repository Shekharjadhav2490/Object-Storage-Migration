package com.wcc.migration.wcc;

import java.io.InterruptedIOException;
import java.util.concurrent.TimeUnit;

/** Shared per-gateway request pacing, including reads and writes. */
final class ApiPacer {
    private final long interval;
    private long last;
    private boolean started;
    ApiPacer(int requestsPerSecond){
        if(requestsPerSecond<1||requestsPerSecond>100)throw new IllegalArgumentException("Invalid API rate");
        interval=1_000_000_000L/requestsPerSecond;
    }
    synchronized void acquire() throws InterruptedIOException {
        try {
            if(started){
                long remaining;
                while((remaining=interval-(System.nanoTime()-last))>0)
                    TimeUnit.NANOSECONDS.sleep(remaining);
            }
            last=System.nanoTime();started=true;
        }catch(InterruptedException ex){
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("API pacing interrupted");
        }
    }
}
