package com.wcc.migration.wcc;

import java.time.LocalDate;
import java.util.function.Consumer;

public interface WccGateway {
    record Revision(long did, String contentId, String revision, LocalDate date, String rule, long bytes) {}
    record Inspection(long did, String contentId, String rule, boolean primaryVerified) {}
    void discover(LocalDate from, LocalDate to, String sourceRule, Consumer<Revision> consumer);
    Inspection inspect(Revision revision, String targetRule);
    int migrate(Revision revision, String targetRule);
    default boolean demo() { return false; }
}
