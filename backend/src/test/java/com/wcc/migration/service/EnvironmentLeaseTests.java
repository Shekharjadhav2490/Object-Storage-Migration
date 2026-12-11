package com.wcc.migration.service;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;
class EnvironmentLeaseTests {
 @TempDir Path dir;
 @Test void preventsConcurrentAndUnresolvedSwitch(){
  String file=dir.resolve("active.lock").toString();
  var dev=EnvironmentLease.acquire(file,"DEV");
  assertThrows(IllegalStateException.class,()->EnvironmentLease.acquire(file,"PROD"));
  dev.close(false);
  assertThrows(IllegalStateException.class,()->EnvironmentLease.acquire(file,"PROD"));
  EnvironmentLease.acquire(file,"DEV").close(true);
  EnvironmentLease.acquire(file,"PROD").close(true);
 }
}
