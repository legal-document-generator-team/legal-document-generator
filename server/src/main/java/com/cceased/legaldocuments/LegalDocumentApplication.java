package com.cceased.legaldocuments;

import com.cceased.legaldocuments.template.ProjectOperations;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class LegalDocumentApplication {

    public static void main(String[] args) {
        if (args.length != 0 && args[0].startsWith("--project-operation=")) {
            System.exit(ProjectOperations.run(args, System.getenv(), System.out, System.err));
        }
        SpringApplication.run(LegalDocumentApplication.class, args);
    }
}
