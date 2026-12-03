package com.hmjai.security;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {
  public record Account(Actor actor, String passwordHash) {}
  private final JdbcTemplate jdbc;
  public UserRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  public Optional<Account> find(String username) {
    return jdbc.query("SELECT id,username,role,password_hash FROM app_users WHERE username=?",
        (r,n) -> new Account(new Actor(r.getObject(1,UUID.class),r.getString(2),r.getString(3)),r.getString(4)), username).stream().findFirst();
  }
  public List<Actor> users() {
    return jdbc.query("SELECT id,username,role FROM app_users WHERE role <> 'SYSTEM' AND password_hash IS NOT NULL ORDER BY created_at",
        (r,n) -> new Actor(r.getObject(1,UUID.class),r.getString(2),r.getString(3)));
  }
  public Actor create(String username, String hash, String role) {
    var actor = new Actor(UUID.randomUUID(), username, role);
    jdbc.update("INSERT INTO app_users(id,username,password_hash,role) VALUES (?,?,?,?)", actor.id(), username, hash, role);
    return actor;
  }
  /** Password-disabled identities in a namespace the login/registration API cannot accept. */
  public Actor createGuest() {
    UUID id=UUID.randomUUID();
    var actor=new Actor(id,"__guest_"+id,"USER",true);
    jdbc.update("INSERT INTO app_users(id,username,password_hash,role) VALUES (?,?,NULL,'USER')",id,actor.username());
    return actor;
  }
  public boolean adminNeedsSeed() {
    return Boolean.TRUE.equals(jdbc.queryForObject("SELECT password_hash IS NULL FROM app_users WHERE id=?",Boolean.class,Actor.ADMIN_ID));
  }
  public void seed(String username, String hash) {
    jdbc.update("UPDATE app_users SET username=?,password_hash=? WHERE id=? AND password_hash IS NULL",username,hash,Actor.ADMIN_ID);
  }
}
