package dev.burst.kopi.session;

import org.junit.jupiter.api.Test;

import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.DescribeSecurityGroupsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeSecurityGroupsResponse;
import software.amazon.awssdk.services.ec2.model.DescribeSubnetsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeSubnetsResponse;
import software.amazon.awssdk.services.ec2.model.DescribeVpcsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeVpcsResponse;
import software.amazon.awssdk.services.ec2.model.Filter;
import software.amazon.awssdk.services.ec2.model.SecurityGroup;
import software.amazon.awssdk.services.ec2.model.Subnet;
import software.amazon.awssdk.services.ec2.model.Vpc;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** An account with two VPCs: every VPC has a security group named "default". */
class DefaultVpcLookupTest {

    /** Applies the EC2 filters kopi uses to a fixed set of VPCs, subnets and groups. */
    static final class TwoVpcs implements Ec2Client {
        final List<Map<String, List<String>>> sgFilters = new ArrayList<>();
        final List<Map<String, List<String>>> subnetFilters = new ArrayList<>();
        final List<Map<String, List<String>>> vpcFilters = new ArrayList<>();

        private final List<Vpc> vpcs = List.of(
                Vpc.builder().vpcId("vpc-other").isDefault(false).build(),
                Vpc.builder().vpcId("vpc-default").isDefault(true).build());
        private final List<Subnet> subnets = List.of(
                Subnet.builder().subnetId("subnet-other").vpcId("vpc-other").defaultForAz(false).build(),
                Subnet.builder().subnetId("subnet-a").vpcId("vpc-default").defaultForAz(true).build(),
                Subnet.builder().subnetId("subnet-private").vpcId("vpc-default").defaultForAz(false).build(),
                Subnet.builder().subnetId("subnet-b").vpcId("vpc-default").defaultForAz(true).build());
        // The other VPC's group comes first, as DescribeSecurityGroups may return it.
        private final List<SecurityGroup> groups = List.of(
                SecurityGroup.builder().groupId("sg-other").groupName("default").vpcId("vpc-other").build(),
                SecurityGroup.builder().groupId("sg-default").groupName("default").vpcId("vpc-default").build());

        private static Map<String, List<String>> asMap(List<Filter> filters) {
            return filters.stream().collect(Collectors.toMap(Filter::name, Filter::values));
        }

        private static boolean matches(Map<String, List<String>> f, String name, String value) {
            return !f.containsKey(name) || f.get(name).contains(value);
        }

        @Override
        public DescribeVpcsResponse describeVpcs(DescribeVpcsRequest req) {
            Map<String, List<String>> f = asMap(req.filters());
            vpcFilters.add(f);
            return DescribeVpcsResponse.builder().vpcs(vpcs.stream()
                    .filter(v -> matches(f, "is-default", String.valueOf(v.isDefault())))
                    .collect(Collectors.toList())).build();
        }

        @Override
        public DescribeSubnetsResponse describeSubnets(DescribeSubnetsRequest req) {
            Map<String, List<String>> f = asMap(req.filters());
            subnetFilters.add(f);
            return DescribeSubnetsResponse.builder().subnets(subnets.stream()
                    .filter(s -> matches(f, "vpc-id", s.vpcId()))
                    .filter(s -> matches(f, "default-for-az", String.valueOf(s.defaultForAz())))
                    .collect(Collectors.toList())).build();
        }

        @Override
        public DescribeSecurityGroupsResponse describeSecurityGroups(DescribeSecurityGroupsRequest req) {
            Map<String, List<String>> f = asMap(req.filters());
            sgFilters.add(f);
            return DescribeSecurityGroupsResponse.builder().securityGroups(groups.stream()
                    .filter(g -> matches(f, "vpc-id", g.vpcId()))
                    .filter(g -> matches(f, "group-name", g.groupName()))
                    .collect(Collectors.toList())).build();
        }

        @Override
        public String serviceName() {
            return "ec2";
        }

        @Override
        public void close() {}
    }

    @Test
    void securityGroupComesFromTheDefaultVpc() throws Exception {
        TwoVpcs ec2 = new TwoVpcs();

        assertEquals("sg-default", Session.getDefaultSecurityGroup(ec2));
        assertEquals(List.of("vpc-default"), ec2.sgFilters.get(0).get("vpc-id"));
    }

    @Test
    void subnetsAreTheDefaultVpcsDefaultSubnets() throws Exception {
        TwoVpcs ec2 = new TwoVpcs();

        assertEquals(List.of("subnet-a", "subnet-b"), Session.getDefaultVpcSubnets(ec2));
        assertEquals(List.of("true"), ec2.vpcFilters.get(0).get("is-default"),
                "the documented DescribeVpcs filter name is is-default");
    }
}
