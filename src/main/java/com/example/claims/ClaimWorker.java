package com.example.claims;
import com.fasterxml.jackson.databind.*;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.*;
@Component class ClaimWorker {
 private final S3Client s3; private final SqsClient sqs; private final DynamoDbClient db; private final ObjectMapper json; private final String bucket,queue,table,agent; private final boolean enabled;
 private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
 ClaimWorker(S3Client s3,SqsClient sqs,DynamoDbClient db,ObjectMapper json,@Value("${claims.bucket}") String bucket,@Value("${claims.queue-url}") String queue,@Value("${claims.table}") String table,@Value("${claims.agent-url}") String agent,@Value("${claims.worker-enabled}") boolean enabled){this.s3=s3;this.sqs=sqs;this.db=db;this.json=json;this.bucket=bucket;this.queue=queue;this.table=table;this.agent=agent;this.enabled=enabled;}
 private AttributeValue s(String v){return AttributeValue.fromS(v);} private AttributeValue n(long v){return AttributeValue.fromN(Long.toString(v));}
 @Scheduled(fixedDelay=1000) public void poll(){
  if(!enabled)return;
  try { for(Message m:sqs.receiveMessage(r->r.queueUrl(queue).maxNumberOfMessages(1).waitTimeSeconds(10)).messages()) process(m); }
  catch(Exception ex){System.err.println("Queue poll failed: "+ex.getClass().getSimpleName());}
 }
 void process(Message m){
  try {
   JsonNode event=json.readTree(m.body()); String id=event.path("claimId").asText(); String key=event.path("key").asText();
   UUID.fromString(id); if(!key.equals("incoming/"+id+".json")) throw new IllegalArgumentException("Unexpected object key");
   String owner=UUID.randomUUID().toString(); long now=Instant.now().getEpochSecond();
   try {db.updateItem(r->r.tableName(table).key(Map.of("claimId",s(id)))
    .updateExpression("SET #st=:processing, leaseOwner=:owner, leaseUntil=:until")
    .conditionExpression("attribute_not_exists(claimId) OR (#st <> :done AND leaseUntil < :now)")
    .expressionAttributeNames(Map.of("#st","status"))
    .expressionAttributeValues(Map.of(":processing",s("PROCESSING"),":owner",s(owner),":until",n(now+60),":done",s("COMPLETE"),":now",n(now))));
   } catch(ConditionalCheckFailedException e){
    var item=db.getItem(r->r.tableName(table).key(Map.of("claimId",s(id))).consistentRead(true)).item();
    if(item!=null && item.containsKey("status") && "COMPLETE".equals(item.get("status").s())) delete(m);
    return;
   }
   String claim=s3.getObjectAsBytes(r->r.bucket(bucket).key(key)).asUtf8String();
   HttpRequest req=HttpRequest.newBuilder(URI.create(agent)).timeout(Duration.ofSeconds(20)).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(claim)).build();
   HttpResponse<String> response=http.send(req,HttpResponse.BodyHandlers.ofString());
   if(response.statusCode()!=200) throw new IllegalStateException("Agent evaluation failed");
   json.readTree(response.body());
   db.updateItem(r->r.tableName(table).key(Map.of("claimId",s(id))).updateExpression("SET #st=:done, #result=:result REMOVE leaseOwner, leaseUntil")
    .conditionExpression("leaseOwner=:owner AND #st=:processing").expressionAttributeNames(Map.of("#st","status","#result","result"))
    .expressionAttributeValues(Map.of(":done",s("COMPLETE"),":result",s(response.body()),":owner",s(owner),":processing",s("PROCESSING"))));
   delete(m);
  } catch(Exception ex){System.err.println("Claim processing failed; message will retry: "+ex.getClass().getSimpleName());}
 }
 private void delete(Message m){sqs.deleteMessage(r->r.queueUrl(queue).receiptHandle(m.receiptHandle()));}
}
