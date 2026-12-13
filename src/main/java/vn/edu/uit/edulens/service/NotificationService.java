package vn.edu.uit.edulens.service;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;
import vn.edu.uit.edulens.repository.ClassMemberRepository;
import java.time.Instant;
import java.util.*;
@Slf4j @Service @RequiredArgsConstructor
public class NotificationService {
 public static final String USER_DESTINATION="/queue/notifications";
 private final SimpMessagingTemplate messagingTemplate;
 private final ClassMemberRepository classMemberRepository;
 private final JdbcTemplate jdbc;
 @Transactional public void notifyClassStudents(UUID classId,String title,String body,Map<String,String> data){
  for(String email:new LinkedHashSet<>(classMemberRepository.findStudentEmailsByCourseClassId(classId))) enqueue(email,classId,title,body,data);
 }
 @Transactional public void notifyUser(String email,UUID classId,String title,String body,Map<String,String> data){ enqueue(email,classId,title,body,data); }
 private void enqueue(String email,UUID classId,String title,String body,Map<String,String> data){
  if(email==null||email.isBlank()||classId==null)return;
  Map<String,String> d=data==null?Map.of():data;
  String type=d.getOrDefault("type", "GENERAL");
  String category=switch(type){case "NEW_ASSIGNMENT"->"ASSIGNMENT";case "GRADE"->"GRADE";case "URGENT_ANNOUNCEMENT","ATTENDANCE_SESSION_OPEN","DEADLINE_REMINDER"->"URGENT";default->"GENERAL";};
  String legacy=switch(type){case "NEW_ASSIGNMENT"->"assign-"+d.get("assignmentId");case "DEADLINE_REMINDER"->"urgent-"+d.get("assignmentId");case "ANNOUNCEMENT","URGENT_ANNOUNCEMENT"->"mat-"+d.get("materialId");case "ATTENDANCE_SESSION_OPEN"->"att-"+d.get("sessionId");case "GRADE"->d.containsKey("submissionId")?"grade-"+d.get("submissionId"):null;default->null;};
  UUID id=UUID.randomUUID(); Instant now=Instant.now(); String t=title==null?"UniClass":title, msg=body==null?"":body;
  jdbc.update("insert into notification_event(id,recipient,class_id,title,body,category,legacy_id,created_at,unread,email_status,attempts,next_attempt) values (?,?,?,?,?,?,?,?,true,'PENDING',0,?)",id,email,classId,t,msg,category,legacy,java.sql.Timestamp.from(now),java.sql.Timestamp.from(now));
  Map<String,Object> payload=Map.of("id","evt-"+id,"classId",classId.toString(),"title",t,"body",msg,"createdAt",now.toString(),"data",d);
  TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCommit(){try{messagingTemplate.convertAndSendToUser(email,USER_DESTINATION,payload);}catch(Exception e){log.warn("STOMP dispatch failed; REST history retained",e);}}});
 }
}
