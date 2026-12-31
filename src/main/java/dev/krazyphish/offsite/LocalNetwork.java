package dev.krazyphish.offsite;

import java.net.Inet6Address;
import java.net.InetAddress;

public class LocalNetwork {
	public static boolean contains(InetAddress address) {
		return address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress()
			|| address instanceof Inet6Address && (address.getAddress()[0] & 0xFE) == 0xFC;
	}
}
