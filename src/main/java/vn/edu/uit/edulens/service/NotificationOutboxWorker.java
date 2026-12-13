package vn.edu.uit.edulens.service;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.UUID;
@Service @RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class NotificationOutboxWorker {
 private final JdbcTemplate jdbc; private final TransactionTemplate tx; private final EmailService email;
 @Scheduled(fixedDelay=2000,initialDelay=5000) public void dispatch(){
  for(int i=0;i<20;i++){
   Boolean found=tx.execute(status->{
    var rows=jdbc.queryForList("select id,recipient,title,body,attempts from notification_event where email_status='PENDING' and next_attempt<=now() order by next_attempt limit 1 for update skip locked");
    if(rows.isEmpty())return false;
    var r=rows.get(0); UUID id=(UUID)r.get("id"); int attempts=((Number)r.get("attempts")).intValue()+1;
    try{email.sendNotificationEmail((String)r.get("recipient"),(String)r.get("title"),(String)r.get("body"));}
    catch(Exception ex){log.warn("Notification email attempt {} failed for event {}: {}", attempts, id, ex.getClass().getSimpleName());jdbc.update("update notification_event set attempts=?,email_status=?,next_attempt=now()+ (? * interval '1 second') where id=?",attempts,attempts>=10?"FAILED":"PENDING",Math.min(3600,30*(1<<Math.min(attempts-1,7))),id);return true;}
    jdbc.update("update notification_event set email_status='SENT',attempts=? where id=?",attempts,id);return true;
   }); if(!Boolean.TRUE.equals(found))break;
  }
 }
}
