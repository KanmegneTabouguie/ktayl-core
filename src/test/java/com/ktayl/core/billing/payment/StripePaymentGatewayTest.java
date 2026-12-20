package com.ktayl.core.billing.payment;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.stripe.StripeClient;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class StripePaymentGatewayTest {
    @Test
    void sendsSepaMinorUnitsAndIdempotencyKeyThroughStripeSdk() throws Exception {
        var body = new AtomicReference<String>();
        var key = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/payment_intents", exchange -> {
            try (exchange) {
                key.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
                body.set(URLDecoder.decode(new String(exchange.getRequestBody().readAllBytes(), UTF_8), UTF_8));
                byte[] response = """
                        {"id":"pi_local","object":"payment_intent","status":"requires_payment_method"}
                        """.getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        try {
            var client = StripeClient.builder().setApiKey("local-test")
                    .setApiBase("http://127.0.0.1:" + server.getAddress().getPort()).build();
            var intent = new StripePaymentGateway(client).createSepaPaymentIntent("retry-1", 12345, "EUR");
            assertThat(intent).isEqualTo(new PaymentGatewayClient.PspIntent("pi_local", "requires_payment_method"));
            assertThat(key.get()).isEqualTo("retry-1");
            assertThat(body.get().split("&")).contains("amount=12345", "currency=eur",
                    "allowed_payment_method_types[0]=sepa_debit");
        } finally {
            server.stop(0);
        }
    }
}
