package com.rbglobal.interview.backendinterview;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class BackendInterviewStarterApplication {

	public static void main(String[] args) {
		SpringApplication.run(BackendInterviewStarterApplication.class, args);
	}

}
