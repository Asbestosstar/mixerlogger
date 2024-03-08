package com.asbestosstar.mixerlogger;

import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

public class FMCInit implements PreLaunchEntrypoint {

	@Override
	public void onPreLaunch() {
		// TODO Auto-generated method stub
		System.out.println("FabricMC MixerLogger");
		MixerLoggerMain.doit();
	}

}
