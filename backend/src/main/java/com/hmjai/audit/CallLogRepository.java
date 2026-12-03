package com.hmjai.audit;

import java.time.Instant;
import java.util.*;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;

@Repository
@DependsOnDatabaseInitialization
public class CallLogRepository {
  public record Call(UUID id, Instant startedAt, String method, String path, Integer httpStatus,
                     String outcome, Long durationMs) {}
  public record Detail(Call call, String requestBody, String responseBody,
                       boolean requestTruncated, boolean responseTruncated, String responseType) {}
  public record Page(List<Call> items, UUID nextCursor) {}
  private final JdbcTemplate jdbc;
  public CallLogRepository(JdbcTemplate source) {
    jdbc = new JdbcTemplate(Objects.requireNonNull(source.getDataSource()));
    jdbc.setQueryTimeout(2);
  }
  @jakarta.annotation.PostConstruct
  public void recoverInterrupted() {
    jdbc.update("UPDATE api_calls SET outcome='INTERRUPTED' WHERE outcome='RUNNING'");
  }
  public void begin(UUID id, String method, String path) {
    jdbc.update("INSERT INTO api_calls(id,method,path) VALUES (?,?,?)",id,method,path);
  }
  public void request(UUID id, String body, boolean truncated) {
    jdbc.update("UPDATE api_calls SET request_body=?,request_truncated=? WHERE id=?",body,truncated,id);
  }
  public void complete(UUID id,int status,String outcome,long duration,String request,String response,
                       boolean requestTruncated,boolean responseTruncated,String responseType) {
    jdbc.update("UPDATE api_calls SET http_status=?,outcome=?,duration_ms=?,request_body=?,response_body=?,"
        +"request_truncated=?,response_truncated=?,response_type=? WHERE id=?",status,outcome,duration,
        request,response,requestTruncated,responseTruncated,responseType,id);
  }
  private static Call call(java.sql.ResultSet rs,int row) throws java.sql.SQLException {
    return new Call(rs.getObject("id",UUID.class),rs.getTimestamp("started_at").toInstant(),
        rs.getString("method"),rs.getString("path"),(Integer)rs.getObject("http_status"),
        rs.getString("outcome"),(Long)rs.getObject("duration_ms"));
  }
  public Page list(String path,String outcome,UUID before) {
    var parameters=new ArrayList<Object>();
    String sql="SELECT id,started_at,method,path,http_status,outcome,duration_ms FROM api_calls WHERE true";
    if(!path.isBlank()) { sql+=" AND strpos(lower(path),lower(?))>0";parameters.add(path); }
    if(!outcome.isBlank()) { sql+=" AND outcome=?";parameters.add(outcome); }
    if(before!=null) { sql+=" AND (started_at,id)<(SELECT started_at,id FROM api_calls WHERE id=?)";parameters.add(before); }
    sql+=" ORDER BY started_at DESC,id DESC LIMIT 51";
    var rows=jdbc.query(sql,CallLogRepository::call,parameters.toArray());
    boolean more=rows.size()>50;
    var items=List.copyOf(rows.subList(0,Math.min(50,rows.size())));
    return new Page(items,more?items.getLast().id():null);
  }
  public Optional<Detail> detail(UUID id) {
    return jdbc.query("SELECT * FROM api_calls WHERE id=?",(rs,row)->new Detail(call(rs,row),
        rs.getString("request_body"),rs.getString("response_body"),rs.getBoolean("request_truncated"),
        rs.getBoolean("response_truncated"),rs.getString("response_type")),id).stream().findFirst();
  }
  @Scheduled(fixedDelay=60000,initialDelay=60000)
  public void prune() {
    jdbc.update("DELETE FROM api_calls WHERE started_at<now()-interval '7 days'");
    jdbc.update("DELETE FROM api_calls WHERE id IN (SELECT id FROM api_calls ORDER BY started_at DESC,id DESC OFFSET 10000 LIMIT 1000)");
  }
}
