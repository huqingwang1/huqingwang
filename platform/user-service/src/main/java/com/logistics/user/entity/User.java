package com.logistics.user.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 用户实体。roles 以逗号分隔存储，如 "USER" / "USER,ADMIN"。
 */
@Getter
@Setter
@Entity
@Table(name = "t_user")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, nullable = false, length = 64)
    private String username;

    @Column(nullable = false)
    private String password;   // BCrypt 密文

    @Column(length = 200)
    private String roles;      // 逗号分隔：USER / ADMIN / AGENT

    @Column(length = 32)
    private String phone;

    private LocalDateTime createdAt = LocalDateTime.now();
}
