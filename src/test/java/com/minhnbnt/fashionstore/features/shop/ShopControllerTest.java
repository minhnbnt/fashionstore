package com.minhnbnt.fashionstore.features.shop;

import com.minhnbnt.fashionstore.config.SecurityConfig;
import com.minhnbnt.fashionstore.dto.shop.ShopRegistrationResponse;
import com.minhnbnt.fashionstore.dto.shop.ShopResponse;
import com.minhnbnt.fashionstore.test.ShopTestFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ShopController.class)
@Import(SecurityConfig.class)
class ShopControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private ShopService shops;

    private static ShopResponse response(UUID id, String status) {
        return ShopTestFixtures.response(id, status);
    }

    private static String validRegisterJson(String name, String slug) {
        return """
            {
              "name": "%s",
              "slug": "%s",
              "description": "Mo ta shop hop le",
              "logoUploadId": "0c111111-1111-1111-1111-111111111111",
              "bannerUploadId": "0c222222-2222-2222-2222-222222222222",
              "phone": "0912345678",
              "address": "123 Pho Hue, Ha Noi",
              "legalName": "NGUYEN VAN A",
              "idNumber": "001202001234",
              "idIssuedDate": "01/01/2021",
              "idIssuedPlace": "Cuc Canh sat QLHC ve TTXH",
              "idFrontUploadId": "0c333333-3333-3333-3333-333333333333",
              "idBackUploadId": "0c444444-4444-4444-4444-444444444444",
              "idSelfieUploadId": "0c555555-5555-5555-5555-555555555555",
              "bankName": "Vietcombank",
              "bankAccount": "0123456789",
              "bankHolder": "NGUYEN VAN A"
            }
            """.formatted(name, slug);
    }

    @Test
    void registerShopReturns201() throws Exception {
        var id = UUID.randomUUID();
        when(shops.register(any(), any())).thenReturn(response(id, "PENDING"));

        mockMvc.perform(post("/api/shops")
                .with(jwt().jwt(builder -> builder.subject(id.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content(validRegisterJson("Shop", "shop")))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void registerShopRejectsBadSlug() throws Exception {
        mockMvc.perform(post("/api/shops")
                .with(jwt())
                .contentType(MediaType.APPLICATION_JSON)
                .content(validRegisterJson("Shop", "Shop Co Dau Cach")))
            .andExpect(status().isBadRequest());
    }

    @Test
    void registerShopRejectsInvalidCccdFormat() throws Exception {
        mockMvc.perform(post("/api/shops")
                .with(jwt())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "name": "Shop",
                      "slug": "shop",
                      "description": "desc",
                      "logoUploadId": "0c111111-1111-1111-1111-111111111111",
                      "bannerUploadId": "0c222222-2222-2222-2222-222222222222",
                      "phone": "0901234567",
                      "address": "Hanoi",
                      "sellerType": "INDIVIDUAL",
                      "legalName": "NGUYEN VAN A",
                      "idNumber": "123456",
                      "idIssuedDate": "01/01/2021",
                      "idIssuedPlace": "CA",
                      "idFrontUploadId": "0c333333-3333-3333-3333-333333333333",
                      "idBackUploadId": "0c444444-4444-4444-4444-444444444444",
                      "idSelfieUploadId": "0c555555-5555-5555-5555-555555555555",
                      "bankName": "VCB",
                      "bankAccount": "123",
                      "bankHolder": "NGUYEN VAN A"
                    }
                    """))
            .andExpect(status().isBadRequest());
    }

    @Test
    void registerShopRejectsMissingMandatoryFields() throws Exception {
        mockMvc.perform(post("/api/shops")
                .with(jwt())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Shop\",\"slug\":\"shop\"}"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void registerShopRejectsNullImportantFields() throws Exception {
        mockMvc.perform(post("/api/shops")
                .with(jwt())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "name": "Shop",
                      "slug": "shop",
                      "description": "desc",
                      "logoUploadId": "0c111111-1111-1111-1111-111111111111",
                      "bannerUploadId": "0c222222-2222-2222-2222-222222222222",
                      "phone": null,
                      "address": null,
                      "legalName": "NGUYEN VAN A",
                      "idNumber": "001202001234",
                      "idIssuedDate": "01/01/2021",
                      "idIssuedPlace": "Cuc QLHC",
                      "idFrontUploadId": "0c333333-3333-3333-3333-333333333333",
                      "idBackUploadId": "0c444444-4444-4444-4444-444444444444",
                      "idSelfieUploadId": "0c555555-5555-5555-5555-555555555555",
                      "bankName": "VCB",
                      "bankAccount": null,
                      "bankHolder": "NGUYEN VAN A"
                    }
                    """))
            .andExpect(status().isBadRequest());
    }

    @Test
    void registerShopRejectsEmptyBody() throws Exception {
        mockMvc.perform(post("/api/shops")
                .with(jwt())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void getShopBySlugIsPublic() throws Exception {
        var id = UUID.randomUUID();
        when(shops.getBySlug("shop")).thenReturn(response(id, "APPROVED"));

        mockMvc.perform(get("/api/shops/shop"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.slug").value("shop"));
    }

    @Test
    void resubmitUsesOwnerIdFromToken() throws Exception {
        var ownerId = UUID.randomUUID();
        var shopId = UUID.randomUUID();
        when(shops.resubmit(eq(ownerId), eq(shopId), isNull())).thenReturn(response(shopId, "PENDING"));

        mockMvc.perform(post("/api/shops/{id}/resubmit", shopId)
                .with(jwt().jwt(builder -> builder.subject(ownerId.toString()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void resubmitWithBodyUsesOwnerIdAndRequest() throws Exception {
        var ownerId = UUID.randomUUID();
        var shopId = UUID.randomUUID();
        when(shops.resubmit(eq(ownerId), eq(shopId), any())).thenReturn(response(shopId, "PENDING"));

        mockMvc.perform(post("/api/shops/{id}/resubmit", shopId)
                .with(jwt().jwt(builder -> builder.subject(ownerId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "name": "Shop Cap Nhat",
                      "description": "Mo ta shop cap nhat",
                      "logoUploadId": "0c111111-1111-1111-1111-111111111111",
                      "bannerUploadId": "0c222222-2222-2222-2222-222222222222",
                      "phone": "0912345678",
                      "address": "123 Pho Hue, Ha Noi",
                      "legalName": "NGUYEN VAN A",
                      "idNumber": "001202001234",
                      "idIssuedDate": "01/01/2021",
                      "idIssuedPlace": "Cuc Canh sat QLHC ve TTXH",
                      "idFrontUploadId": "0c333333-3333-3333-3333-333333333333",
                      "idBackUploadId": "0c444444-4444-4444-4444-444444444444",
                      "idSelfieUploadId": "0c555555-5555-5555-5555-555555555555",
                      "bankName": "Vietcombank",
                      "bankAccount": "0123456789",
                      "bankHolder": "NGUYEN VAN A"
                    }
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void resubmitWithInvalidBodyReturns400() throws Exception {
        var ownerId = UUID.randomUUID();
        var shopId = UUID.randomUUID();

        mockMvc.perform(post("/api/shops/{id}/resubmit", shopId)
                .with(jwt().jwt(builder -> builder.subject(ownerId.toString())))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "name": "Shop Cap Nhat",
                      "description": "Mo ta",
                      "logoUploadId": "0c111111-1111-1111-1111-111111111111",
                      "bannerUploadId": "0c222222-2222-2222-2222-222222222222",
                      "phone": "0912345678",
                      "address": "Ha Noi",
                      "legalName": "NGUYEN VAN A",
                      "idNumber": "123",
                      "idIssuedDate": "2021-01-01",
                      "idIssuedPlace": "CA",
                      "idFrontUploadId": "0c333333-3333-3333-3333-333333333333",
                      "idBackUploadId": "0c444444-4444-4444-4444-444444444444",
                      "idSelfieUploadId": "0c555555-5555-5555-5555-555555555555",
                      "bankName": "Vietcombank",
                      "bankAccount": "0123456789",
                      "bankHolder": "NGUYEN VAN A"
                    }
                    """))
            .andExpect(status().isBadRequest());
    }

    @Test
    void getRegistrationReturns200ForAuthenticatedOwner() throws Exception {
        var ownerId = UUID.randomUUID();
        var shopId = UUID.randomUUID();
        var reg = new ShopRegistrationResponse(
            shopId, "Shop Cu", "shop-cu", "Mo ta",
            "https://s3/logo.webp", UUID.randomUUID(),
            "https://s3/banner.webp", UUID.randomUUID(),
            "0912345678", "Ha Noi", "INDIVIDUAL",
            "NGUYEN VAN A", "001202001234", "01/01/2021", "Cuc QLHC", null,
            "https://s3/front?sig=1", UUID.randomUUID(),
            "https://s3/back?sig=1", UUID.randomUUID(),
            "https://s3/selfie?sig=1", UUID.randomUUID(),
            null, null,
            "Vietcombank", "0123456789", "NGUYEN VAN A",
            "REJECTED", "Ảnh CCCD bị mờ", "REJECTED", "Ảnh CCCD bị mờ"
        );
        when(shops.getRegistration(ownerId, shopId)).thenReturn(reg);

        mockMvc.perform(get("/api/shops/{id}/registration", shopId)
                .with(jwt().jwt(builder -> builder.subject(ownerId.toString()))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.slug").value("shop-cu"))
            .andExpect(jsonPath("$.statusReason").value("Ảnh CCCD bị mờ"))
            .andExpect(jsonPath("$.legalName").value("NGUYEN VAN A"));
    }

    @Test
    void getRegistrationWithoutTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/shops/{id}/registration", UUID.randomUUID()))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void resubmitWithoutTokenIsUnauthorized() throws Exception {
        mockMvc.perform(post("/api/shops/{id}/resubmit", UUID.randomUUID()))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void registerShopRejectsBadIdIssuedDateFormat() throws Exception {
        mockMvc.perform(post("/api/shops")
                .with(jwt())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "name": "Shop",
                      "slug": "shop-bad-date",
                      "description": "Mo ta shop hop le",
                      "logoUploadId": "0c111111-1111-1111-1111-111111111111",
                      "bannerUploadId": "0c222222-2222-2222-2222-222222222222",
                      "phone": "0912345678",
                      "address": "123 Pho Hue, Ha Noi",
                      "legalName": "NGUYEN VAN A",
                      "idNumber": "001202001234",
                      "idIssuedDate": "2021-01-01",
                      "idIssuedPlace": "Cuc Canh sat QLHC ve TTXH",
                      "idFrontUploadId": "0c333333-3333-3333-3333-333333333333",
                      "idBackUploadId": "0c444444-4444-4444-4444-444444444444",
                      "idSelfieUploadId": "0c555555-5555-5555-5555-555555555555",
                      "bankName": "Vietcombank",
                      "bankAccount": "0123456789",
                      "bankHolder": "NGUYEN VAN A"
                    }
                    """))
            .andExpect(status().isBadRequest());
    }

    @Test
    void registerShopRejectsUnknownSellerType() throws Exception {
        mockMvc.perform(post("/api/shops")
                .with(jwt())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "name": "Shop",
                      "slug": "shop-bad-type",
                      "description": "Mo ta shop hop le",
                      "logoUploadId": "0c111111-1111-1111-1111-111111111111",
                      "bannerUploadId": "0c222222-2222-2222-2222-222222222222",
                      "phone": "0912345678",
                      "address": "123 Pho Hue, Ha Noi",
                      "sellerType": "PERSONAL",
                      "legalName": "NGUYEN VAN A",
                      "idNumber": "001202001234",
                      "idIssuedDate": "01/01/2021",
                      "idIssuedPlace": "Cuc Canh sat QLHC ve TTXH",
                      "idFrontUploadId": "0c333333-3333-3333-3333-333333333333",
                      "idBackUploadId": "0c444444-4444-4444-4444-444444444444",
                      "idSelfieUploadId": "0c555555-5555-5555-5555-555555555555",
                      "bankName": "Vietcombank",
                      "bankAccount": "0123456789",
                      "bankHolder": "NGUYEN VAN A"
                    }
                    """))
            .andExpect(status().isBadRequest());
    }
}


