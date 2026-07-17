package gateway.grpc;

import frontend.AuctionServiceGrpc;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

// Wires up the gRPC channel and stub towards the auction front-end. The host
// and port come from application.yml (auction.grpc.*), so the same build runs
// against a local cluster or a containerised one.
@Configuration
public class GrpcClientConfig {

    @Bean(destroyMethod = "shutdown")
    public ManagedChannel auctionChannel(@Value("${auction.grpc.host}") String host,
                                         @Value("${auction.grpc.port}") int port) {
        return ManagedChannelBuilder.forAddress(host, port)
                .usePlaintext()
                .build();
    }

    @Bean
    public AuctionServiceGrpc.AuctionServiceBlockingStub auctionStub(ManagedChannel channel) {
        return AuctionServiceGrpc.newBlockingStub(channel);
    }
}
