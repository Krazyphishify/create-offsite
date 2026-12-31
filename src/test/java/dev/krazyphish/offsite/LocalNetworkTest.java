package dev.krazyphish.offsite;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.InetAddress;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class LocalNetworkTest {
	@ParameterizedTest
	@CsvSource({
		"127.0.0.1,true", "192.168.1.50,true", "10.0.0.1,true", "172.17.0.1,true", "169.254.1.1,true",
		"::1,true", "fe80::1,true", "fc00::1,true", "fd12:3456::1,true", "::ffff:192.168.1.5,true",
		"8.8.8.8,false", "172.32.0.1,false", "192.169.0.1,false", "100.64.0.1,false",
		"2001:4860:4860::8888,false", "fb00::1,false", "::ffff:8.8.8.8,false",
	})
	void onlyPrivateAddressesCount(String address, boolean expected) throws Exception {
		assertEquals(expected, LocalNetwork.contains(InetAddress.getByName(address)));
	}
}
