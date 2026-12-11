package com.nova.todomanager;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * To-Do List Manager (Web version).
 * One Spring Boot app serves both the REST API and the static front end.
 */
@SpringBootApplication
public class TodoWebApplication {

    public static void main(String[] args) {
        SpringApplication.run(TodoWebApplication.class, args);
    }
}
