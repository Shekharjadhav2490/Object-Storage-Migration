package com.wcc.migration.service;

import com.wcc.migration.wcc.MigrationSettings;
import jakarta.annotation.PostConstruct;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
@DependsOnDatabaseInitialization
public class NotificationService {
    private final JdbcTemplate db;
    private final MigrationSettings settings;
    private final ObjectProvider<JavaMailSender> mail;
    private final Environment env;
    public NotificationService(JdbcTemplate db,MigrationSettings settings,ObjectProvider<JavaMailSender> mail,Environment env){
        this.db=db;this.settings=settings;this.mail=mail;this.env=env;
    }
    private String from(){return env.getProperty("mig.mail-from","");}
    private String[] recipients(){return Arrays.stream(env.getProperty("mig.mail-to","").split(",")).map(String::strip).filter(s->!s.isBlank()).toArray(String[]::new);}
    @PostConstruct void validate(){
        if(!settings.notifications())return;
        if(mail.getIfAvailable()==null||from().isBlank()||recipients().length==0||
          !env.getProperty("spring.mail.properties.mail.smtp.starttls.required",Boolean.class,false))
            throw new IllegalArgumentException("Notifications require approved SMTP, sender, recipients and mandatory STARTTLS");
        if(recipients().length>20)throw new IllegalArgumentException("Maximum 20 configured recipients");
        for(String address:recipients())validateAddress(address);
        validateAddress(from());
    }
    private void validateAddress(String address){
        try{new jakarta.mail.internet.InternetAddress(address,true).validate();}
        catch(jakarta.mail.internet.AddressException ex){throw new IllegalArgumentException("Invalid configured notification address");}
    }
    private record Pending(long id,String job,String type){}
    @Scheduled(fixedDelay=15000,initialDelay=15000)
    public void sendPending(){
        if(!settings.notifications())return;
        // Sending state is deliberately not replayed after a crash; delivery may already have occurred.
        var rows=db.query("""
           SELECT N.EVENT_ID,E.JOB_ID,E.EVENT_TYPE FROM MIG_NOTIFICATION N JOIN MIG_JOB_EVENT E ON E.ID=N.EVENT_ID
           WHERE N.STATUS='PENDING' ORDER BY N.EVENT_ID FETCH FIRST 10 ROWS ONLY
           """,(r,n)->new Pending(r.getLong(1),r.getString(2),r.getString(3)));
        for(var row:rows){
            if(db.update("UPDATE MIG_NOTIFICATION SET STATUS='SENDING' WHERE EVENT_ID=? AND STATUS='PENDING'",row.id())!=1)continue;
            try{
                var msg=new SimpleMailMessage();
                msg.setFrom(from());msg.setTo(recipients());
                msg.setSubject("WCC migration: "+row.type());
                // No content IDs, document metadata, credentials or remote diagnostics in email.
                msg.setText("Migration job reference: "+row.job()+"\nEvent: "+row.type()+"\nReview the authorized migration dashboard for details.");
                mail.getObject().send(msg);
                db.update("UPDATE MIG_NOTIFICATION SET STATUS='SENT',SENT_AT=? WHERE EVENT_ID=?",Timestamp.from(Instant.now()),row.id());
            }catch(RuntimeException ex){
                db.update("UPDATE MIG_NOTIFICATION SET STATUS='UNKNOWN',ERROR_CODE='SMTP_OUTCOME_UNCERTAIN' WHERE EVENT_ID=?",row.id());
            }
        }
    }
}
