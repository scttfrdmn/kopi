package dev.burst.kopi.session;

import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ecs.EcsClient;
import software.amazon.awssdk.services.s3.S3AsyncClient;

/**
 * The AWS clients one session uses. {@link Session#clientFactory} creates
 * them; tests substitute in-memory fakes (the SDK clients are interfaces).
 */
record AwsClients(S3AsyncClient s3, EcsClient ecs, Ec2Client ec2) {

    /** Real clients for {@code region}, honouring {@code AWS_ENDPOINT_URL}. */
    static AwsClients forRegion(String region) {
        return new AwsClients(
                Session.buildS3Client(region),
                Session.buildEcsClient(region),
                Session.buildEc2Client(region));
    }
}
