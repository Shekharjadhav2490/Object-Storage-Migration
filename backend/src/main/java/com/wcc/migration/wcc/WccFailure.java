package com.wcc.migration.wcc;

public class WccFailure extends RuntimeException {
    public final Integer httpStatus;
    public final String code;
    public final boolean transientError;
    public WccFailure(Integer httpStatus, String code, String message, boolean transientError) {
        super(message);
        this.httpStatus=httpStatus; this.code=code; this.transientError=transientError;
    }
}
