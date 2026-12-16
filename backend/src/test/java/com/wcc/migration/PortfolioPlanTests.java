package com.wcc.migration;
import com.wcc.migration.api.PortfolioController;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PortfolioPlanTests {
 @Test void inclusiveNonOverlappingRanges(){
  var c=new PortfolioController(null);
  var rows=c.plan(LocalDate.parse("2024-02-27"),LocalDate.parse("2024-03-03"),3);
  assertEquals(2,rows.size());
  assertEquals(LocalDate.parse("2024-02-29"),rows.getFirst().toDate());
  assertEquals(rows.getFirst().toDate().plusDays(1),rows.getLast().fromDate());
  assertEquals(LocalDate.parse("2024-03-03"),rows.getLast().toDate());
 }
}
