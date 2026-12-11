package com.wcc.migration.api;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class ExcelReportController {
    private final JdbcTemplate db;
    private final OperationsController ops;
    public ExcelReportController(JdbcTemplate db,OperationsController ops){this.db=db;this.ops=ops;}
    private void row(Sheet sheet,Object... values){
        Row row=sheet.createRow(sheet.getPhysicalNumberOfRows());
        for(int i=0;i<values.length;i++){
            Cell cell=row.createCell(i);
            Object value=values[i];
            // IDs and exact byte counts are strings to preserve integer precision in Excel.
            cell.setCellValue(value==null?"":String.valueOf(value));
        }
    }
    private Sheet sheet(Workbook book,String name,String... headings){
        Sheet sheet=book.createSheet(name);row(sheet,(Object[])headings);sheet.createFreezePane(0,1);
        CellStyle style=book.createCellStyle();Font font=book.createFont();font.setBold(true);style.setFont(font);
        style.setFillForegroundColor(IndexedColors.LIGHT_CORNFLOWER_BLUE.getIndex());style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        for(int i=0;i<headings.length;i++){sheet.getRow(0).getCell(i).setCellStyle(style);sheet.setColumnWidth(i,Math.min(60,Math.max(18,headings[i].length()+4))*256);}
        return sheet;
    }
    @GetMapping("/jobs/{id}/report.xlsx")
    ResponseEntity<byte[]> report(@PathVariable String id,@RequestParam(defaultValue="") String status)throws IOException{
        var summary=ops.summary(id);
        try(var book=new XSSFWorkbook();var out=new ByteArrayOutputStream()){
            var overview=sheet(book,"Summary","Metric","Value");
            row(overview,"Job ID",id);row(overview,"Generated UTC",Instant.now());row(overview,"Filter",status.isBlank()?"ALL":status);
            row(overview,"Unique content IDs",summary.get("uniqueContentIds"));row(overview,"Logical bytes",summary.get("logicalBytes"));row(overview,"Verified bytes",summary.get("verifiedBytes"));
            @SuppressWarnings("unchecked") var states=(Map<String,Long>)summary.get("states");
            states.forEach((k,v)->row(overview,k,v));
            var revisions=sheet(book,"Revisions","dID","Content ID","Revision","Date","Source","Target","Bytes","Status","HTTP","Error code","Error details","Attempts");
            int offset=0,total=0;
            do{
                var page=ops.items(id,status,offset,1000);total=(int)Math.min(page.total(),10000);
                for(var item:page.items())row(revisions,item.did(),item.contentId(),item.revision(),item.contentDate(),item.sourceRule(),item.targetRule(),item.bytes(),item.status(),item.httpStatus(),item.errorCode(),item.errorMessage(),item.attempts());
                if(page.items().isEmpty())break;offset+=page.items().size();
            }while(offset<total);
            row(overview,"Exported revision rows",offset);row(overview,"Note","Pilot limit 10,000; live data may change during export. Summary covers the whole job.");
            var daily=sheet(book,"Daily verified","UTC day","Verified revisions","Logical bytes");
            var monthly=sheet(book,"Monthly verified","UTC month","Verified revisions","Logical bytes");
            Map<String,long[]> days=new TreeMap<>(),months=new TreeMap<>();
            db.query("SELECT VERIFIED_AT,FILE_SIZE_BYTES FROM MIG_CONTENT WHERE JOB_ID=? AND STATUS='SUCCESS' AND VERIFIED_AT IS NOT NULL",r->{
                var stamp=r.getTimestamp(1).toInstant().atZone(ZoneOffset.UTC);
                for(var entry:List.of(days.computeIfAbsent(stamp.toLocalDate().toString(),k->new long[2]),months.computeIfAbsent(YearMonth.from(stamp).toString(),k->new long[2]))){entry[0]++;entry[1]+=r.getLong(2);}
            },id);
            days.forEach((k,v)->row(daily,k,v[0],v[1]));months.forEach((k,v)->row(monthly,k,v[0],v[1]));
            var attempts=sheet(book,"Attempt errors","dID","Attempt","Started UTC","Ended UTC","HTTP","Code","Details");
            db.query("""
                SELECT C.DID,A.ATTEMPT_NO,A.STARTED_AT,A.ENDED_AT,A.HTTP_STATUS,A.ERROR_CODE,A.ERROR_MESSAGE
                FROM MIG_ATTEMPT A JOIN MIG_CONTENT C ON C.ID=A.MIG_CONTENT_ID
                WHERE C.JOB_ID=? AND A.ERROR_CODE IS NOT NULL ORDER BY A.ID FETCH FIRST 20000 ROWS ONLY
                """,r->{row(attempts,r.getLong(1),r.getInt(2),r.getTimestamp(3),r.getTimestamp(4),r.getObject(5),r.getString(6),r.getString(7));},id);
            row(overview,"Attempt errors","Up to 20,000 error attempts across the job");
            book.write(out);
            return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=migration-report.xlsx")
              .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).body(out.toByteArray());
        }
    }
}
