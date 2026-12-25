package dev.ripple.platform;

import dev.ripple.platform.report.ImpactDemo;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.io.IOException;
import java.nio.file.Path;

@SpringBootApplication
public class RippleApplication {

    public static void main(String[] args) throws IOException {
        if (args.length > 0 && args[0].equals("impact-demo")) {
            if (args.length > 2) {
                throw new IllegalArgumentException("Usage: impact-demo [fixture-root]");
            }
            ImpactDemo.run(Path.of(args.length == 2 ? args[1] : "fixtures"));
            return;
        }
        SpringApplication.run(RippleApplication.class, args);
    }
}
