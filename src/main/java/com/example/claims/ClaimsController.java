package com.example.claims;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.*;
@RestController @RequestMapping("/claims") class ClaimsController {
 private final S3Client s3; private final DynamoDbClient db; private final String bucket,table;
 ClaimsController(S3Client s3,DynamoDbClient db,@Value("${claims.bucket}") String bucket,@Value("${claims.table}") String table){this.s3=s3;this.db=db;this.bucket=bucket;this.table=table;}
 @PostMapping(consumes=MediaType.APPLICATION_JSON_VALUE) ResponseEntity<?> upload(@RequestBody byte[] body){
  if(body.length==0 || body.length>100_000) return ResponseEntity.badRequest().body(Map.of("error","JSON payload must be 1-100000 bytes"));
  String id=UUID.randomUUID().toString();
  s3.putObject(b->b.bucket(bucket).key("incoming/"+id+".json").contentType("application/json"),RequestBody.fromBytes(body));
  return ResponseEntity.accepted().body(Map.of("claimId",id,"status","UPLOADED"));
 }
 @GetMapping("/{id}") ResponseEntity<?> status(@PathVariable UUID id){
  var item=db.getItem(b->b.tableName(table).key(Map.of("claimId",AttributeValue.fromS(id.toString()))).consistentRead(true)).item();
  if(item==null || item.isEmpty()) return ResponseEntity.ok(Map.of("claimId",id.toString(),"status","UPLOADED_OR_NOT_FOUND"));
  Map<String,String> result=new LinkedHashMap<>();
  for(String k:List.of("claimId","status","result")) if(item.containsKey(k)) result.put(k,item.get(k).s());
  return ResponseEntity.ok(result);
 }
}
