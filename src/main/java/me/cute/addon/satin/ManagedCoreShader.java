package me.cute.addon.satin;

import net.minecraft.client.gl.ShaderProgram;
import me.cute.addon.satin.uniform.UniformFinder;

public interface ManagedCoreShader extends UniformFinder {
   ShaderProgram getProgram();

   void release();
}
