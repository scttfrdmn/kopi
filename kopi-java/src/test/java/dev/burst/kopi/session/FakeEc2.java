package dev.burst.kopi.session;

import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeSecurityGroupsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeSecurityGroupsResponse;
import software.amazon.awssdk.services.ec2.model.DescribeSubnetsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeSubnetsResponse;
import software.amazon.awssdk.services.ec2.model.DescribeVpcsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeVpcsResponse;
import software.amazon.awssdk.services.ec2.model.SecurityGroup;
import software.amazon.awssdk.services.ec2.model.Subnet;
import software.amazon.awssdk.services.ec2.model.Vpc;

/** A region with one default VPC, one subnet and its default security group. */
public final class FakeEc2 implements Ec2Client {

    @Override
    public String serviceName() {
        return "ec2";
    }

    @Override
    public void close() {}

    @Override
    public DescribeVpcsResponse describeVpcs(DescribeVpcsRequest req) {
        return DescribeVpcsResponse.builder()
                .vpcs(Vpc.builder().vpcId("vpc-default").isDefault(true).build())
                .build();
    }

    @Override
    public DescribeSubnetsResponse describeSubnets(DescribeSubnetsRequest req) {
        return DescribeSubnetsResponse.builder()
                .subnets(Subnet.builder().subnetId("subnet-1").vpcId("vpc-default").build())
                .build();
    }

    @Override
    public DescribeSecurityGroupsResponse describeSecurityGroups(DescribeSecurityGroupsRequest req) {
        return DescribeSecurityGroupsResponse.builder()
                .securityGroups(SecurityGroup.builder().groupId("sg-default").groupName("default")
                        .vpcId("vpc-default").build())
                .build();
    }
}
