package com.asbestosstar.mixerlogger;

import java.util.List;
import java.util.Set;

import cpw.mods.modlauncher.api.IEnvironment;
import cpw.mods.modlauncher.api.ITransformationService;
import cpw.mods.modlauncher.api.ITransformer;
import cpw.mods.modlauncher.api.IncompatibleEnvironmentException;

public class MCFInit implements ITransformationService {

	boolean go = goo();

	@Override
	public void initialize(IEnvironment arg0) {
		// TODO Auto-generated method stub

	}

	public boolean goo() {
		// TODO Auto-generated method stub
		MixerLoggerMain.doit();
		return true;
	}

	@Override
	public String name() {
		// TODO Auto-generated method stub
		return "mixerlogger";
	}

	@Override
	public void onLoad(IEnvironment arg0, Set<String> arg1) throws IncompatibleEnvironmentException {
		// TODO Auto-generated method stub

	}

	@Override
	public List<ITransformer> transformers() {
		// TODO Auto-generated method stub
		return List.of();
	}
	
}
