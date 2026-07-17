package gateway.api;

import gateway.grpc.BackendUnavailableException;
import gateway.service.AuctionGatewayService;
import gateway.service.ItemNotFoundException;
import gateway.service.ItemSummary;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Web-slice tests: the HTTP contract (paths, JSON shapes, status codes,
// validation errors) with the service mocked out.
@WebMvcTest(AuctionController.class)
class AuctionControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private AuctionGatewayService service;

    @Test
    void registeringAUserReturns201WithId() throws Exception {
        when(service.registerUser("a@b.com")).thenReturn(5);

        mvc.perform(post("/api/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@b.com\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value(5));
    }

    @Test
    void blankEmailFailsValidationWith400() throws Exception {
        mvc.perform(post("/api/users")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.email").exists());
    }

    @Test
    void listingItemsReturnsJsonArray() throws Exception {
        when(service.listItems()).thenReturn(
                List.of(new ItemSummary(1, "PC", "Gaming PC", 500, 700)));

        mvc.perform(get("/api/items"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].itemId").value(1))
                .andExpect(jsonPath("$[0].highestBid").value(700));
    }

    @Test
    void unknownItemIs404ProblemDetail() throws Exception {
        when(service.getItem(42)).thenThrow(new ItemNotFoundException(42));

        mvc.perform(get("/api/items/42"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").exists());
    }

    @Test
    void bidResponseCarriesAcceptedFlag() throws Exception {
        when(service.placeBid(1, 2, 300)).thenReturn(true);

        mvc.perform(post("/api/items/1/bids")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":2,\"price\":300}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(true));
    }

    @Test
    void negativePriceFailsValidation() throws Exception {
        mvc.perform(post("/api/items/1/bids")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":2,\"price\":-5}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void clusterOutageIs503() throws Exception {
        when(service.getItem(anyInt()))
                .thenThrow(new BackendUnavailableException("down", null));

        mvc.perform(get("/api/items/1"))
                .andExpect(status().isServiceUnavailable());
    }
}
