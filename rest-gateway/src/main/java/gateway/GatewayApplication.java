package gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

// REST gateway in front of the replicated auction cluster: exposes the gRPC
// front-end as a JSON/HTTP API with validation, error mapping and an audit log.
@SpringBootApplication
public class GatewayApplication {
    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
