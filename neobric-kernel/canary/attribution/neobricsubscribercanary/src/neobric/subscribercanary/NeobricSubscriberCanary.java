package neobric.subscribercanary;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;

@Mod("neobricsubscribercanary")
public final class NeobricSubscriberCanary {
	public NeobricSubscriberCanary(IEventBus modBus) {
		System.out.println("[NeobricSubscriberCanary] constructed");
	}
}
