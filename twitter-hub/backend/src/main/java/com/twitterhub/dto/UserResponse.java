package com.twitterhub.dto;

import com.twitterhub.entity.User;
import java.time.Instant;

public class UserResponse {
    public Long id;
    public String username;
    public String email;
    public Integer age;
    public Instant createdAt;

    public static UserResponse from(User u) {
        UserResponse r = new UserResponse();
        r.id = u.getId();
        r.username = u.getUsername();
        r.email = u.getEmail();
        r.age = u.getAge();
        r.createdAt = u.getCreatedAt();
        return r;
    }
}
