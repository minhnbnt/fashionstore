package com.minhnbnt.fashionstore.config;

import java.net.URI;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Presigned URL (upload PUT, KYC GET) do browser gọi trực tiếp nên phải mang
 * {@code s3.public-base-url}, dù thao tác server-side của S3Client vẫn đi qua
 * {@code s3.endpoint} internal.
 */
class S3PresignEndpointConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(S3Config.class)
        .withPropertyValues(
            "s3.endpoint=http://internal-s3:9000",
            "s3.public-base-url=http://public-s3:9000",
            "s3.region=us-east-1",
            "s3.access-key=fashionstore",
            "s3.secret-key=passwordpassword",
            "s3.bucket=fashionstore"
        );

    @Test
    void presignedPutCarriesPublicBaseUrl() {

        runner.run(context -> {
            var presigner = context.getBean(S3Presigner.class);

            var url = presigner.presignPutObject(PutObjectPresignRequest.builder()
                    .signatureDuration(Duration.ofMinutes(10))
                    .putObjectRequest(PutObjectRequest.builder()
                        .bucket("fashionstore")
                        .key("product/put-check.png")
                        .contentType("image/png")
                        .build())
                    .build())
                .url().toString();

            assertThat(url).startsWith("http://public-s3:9000/fashionstore/product/");
            assertThat(url).contains("X-Amz-Signature=");
        });
    }

    @Test
    void presignedGetCarriesPublicBaseUrl() {

        runner.run(context -> {
            var presigner = context.getBean(S3Presigner.class);

            var url = presigner.presignGetObject(GetObjectPresignRequest.builder()
                    .signatureDuration(Duration.ofMinutes(15))
                    .getObjectRequest(GetObjectRequest.builder()
                        .bucket("fashionstore")
                        .key("kyc/get-check.png")
                        .build())
                    .build())
                .url().toString();

            assertThat(url).startsWith("http://public-s3:9000/fashionstore/kyc/");
        });
    }

    @Test
    void presignerEndpointDiffersFromClientEndpoint() {

        // Cấu hình sai nổi tiếng: presigner nhận nhầm s3.endpoint → URL ra domain internal.
        // Test này ghim hành vi đúng khi hai property trỏ hai địa chỉ khác nhau.
        runner.run(context -> {
            var presigner = context.getBean(S3Presigner.class);

            var url = presigner.presignGetObject(GetObjectPresignRequest.builder()
                    .signatureDuration(Duration.ofMinutes(1))
                    .getObjectRequest(GetObjectRequest.builder()
                        .bucket("fashionstore")
                        .key("misc/host-check.png")
                        .build())
                    .build())
                .url().toString();

            assertThat(URI.create(url).getHost()).isEqualTo("public-s3");
            assertThat(url).doesNotContain("internal-s3");
        });
    }
}
