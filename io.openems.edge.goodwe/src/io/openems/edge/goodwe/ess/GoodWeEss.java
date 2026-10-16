package io.openems.edge.goodwe.ess;

import io.openems.common.channel.Level;
import io.openems.edge.common.channel.Doc;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.ess.api.SymmetricEss;
import io.openems.edge.goodwe.common.GoodWe;

public interface GoodWeEss extends GoodWe, SymmetricEss, OpenemsComponent {

	public static enum ChannelId implements io.openems.edge.common.channel.ChannelId {
		FEED_POWER_PARA_INVALID(Doc.of(Level.FAULT) //
				.text("Configured feed-in limit must not be negative; hardware feed-in limitation is not applied")), //
		;
		private final Doc doc;

		private ChannelId(Doc doc) {
			this.doc = doc;
		}

		@Override
		public Doc doc() {
			return this.doc;
		}
	}

}
