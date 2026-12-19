package com.languageapp.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableAsync
@SpringBootApplication
@EnableScheduling
public class BackendApplication {

	public static void main(String[] args) throws java.sql.SQLException {
		if (java.util.Arrays.equals(args, new String[]{"--migrate-only"})) {
			com.languageapp.backend.config.migration.ReleaseMigration.run();
			return;
		}
		SpringApplication.run(BackendApplication.class, args);
	}

}
