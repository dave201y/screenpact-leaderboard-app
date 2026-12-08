package com.screenpact.app;

import com.getcapacitor.BridgeActivity;

import android.os.Bundle;

public class MainActivity extends BridgeActivity {
	@Override
	public void onCreate(Bundle savedInstanceState) {
		registerPlugin(ScreenTimePlugin.class);
		super.onCreate(savedInstanceState);
		ScreenTimeSyncWorker.schedule(this);
	}

	@Override
	public void onResume() {
		super.onResume();
		ScreenTimeSyncWorker.syncNow(this);
	}
}
