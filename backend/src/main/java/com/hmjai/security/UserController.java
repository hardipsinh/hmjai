package com.hmjai.security;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/users")
public class UserController {
  public record NewUser(String username,String password,String role) {}
  private final UserRepository users;
  private final AuthService auth;
  public UserController(UserRepository users,AuthService auth) { this.users=users;this.auth=auth; }
  @GetMapping public List<Actor> users() { return users.users(); }
  @PostMapping @ResponseStatus(HttpStatus.CREATED) public Actor create(@RequestBody NewUser user) {
    return auth.create(user.username(),user.password(),user.role()==null ? "USER" : user.role());
  }
}
