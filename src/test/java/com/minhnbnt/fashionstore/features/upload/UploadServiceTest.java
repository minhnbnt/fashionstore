package com.minhnbnt.fashionstore.features.upload;

import com.minhnbnt.fashionstore.TestcontainersConfiguration;
import com.minhnbnt.fashionstore.dto.upload.PresignRequest;
import com.minhnbnt.fashionstore.dto.upload.UploadPurpose;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class UploadServiceTest {

    private static final UUID OWNER_ID = UUID.randomUUID();

    @Autowired
    private UploadService uploadService;

    @Autowired
    private UploadRepository uploads;

    @Value("${s3.bucket}")
    private String bucket;

    @Test
    void presignCreatesRowAndReturnsUploadId() {
        var response = uploadService.presign(new PresignRequest("image/png", null), OWNER_ID);

        var row = uploads.findById(response.uploadId()).orElseThrow();
        assertThat(row.getContentType()).isEqualTo("image/png");
        assertThat(row.getS3Key()).doesNotContain("/").endsWith(".png");

        assertThat(response.uploadUrl())
            .contains("/" + bucket + "/" + row.getS3Key() + "?")
            .contains("X-Amz-Signature=");
        assertThat(response.expiresAt()).isNotNull();
    }

    @Test
    void kycPurposePutsKeyUnderKycPrefix() {
        var response = uploadService.presign(new PresignRequest("image/jpeg", UploadPurpose.KYC), OWNER_ID);

        var row = uploads.findById(response.uploadId()).orElseThrow();
        assertThat(row.getS3Key()).startsWith("kyc/" + OWNER_ID + "/");
        assertThat(response.uploadUrl()).contains("/" + bucket + "/" + row.getS3Key() + "?");
    }

    @Test
    void mediaPurposeKeepsRootPrefix() {
        var response = uploadService.presign(new PresignRequest("image/webp", UploadPurpose.MEDIA), OWNER_ID);

        var row = uploads.findById(response.uploadId()).orElseThrow();
        assertThat(row.getS3Key()).doesNotContain("/");
    }

    @Test
    void kycPurposeAllowsPdfUpload() {
        var response = uploadService.presign(new PresignRequest("application/pdf", UploadPurpose.KYC), OWNER_ID);

        var row = uploads.findById(response.uploadId()).orElseThrow();
        assertThat(row.getContentType()).isEqualTo("application/pdf");
        assertThat(row.getS3Key()).startsWith("kyc/" + OWNER_ID + "/").endsWith(".pdf");
    }

    @Test
    void mediaPurposeRejectsPdfUpload() {
        assertThatThrownBy(() ->
            uploadService.presign(new PresignRequest("application/pdf", UploadPurpose.MEDIA), OWNER_ID))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() ->
            uploadService.presign(new PresignRequest("application/pdf", null), OWNER_ID))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }
}
