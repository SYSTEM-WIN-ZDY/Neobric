/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.transform;
import net.neobric.kernel.util.NeobricLog;
import org.objectweb.asm.*;import org.objectweb.asm.tree.*;
/** Old fallback seams stand down, at each call, for as long as the final woven source callback is permitted to run. */
public final class PostMixinCallbackPriority implements ClassTransformer {
 @Override public AnchorSet anchors(){return AnchorSet.scanned("final source callback ownership of previously inserted fallback seams");}
 @Override public byte[] transform(String name,byte[]bytes,TransformContext context){
  if(bytes==null)return null;ClassNode node=new ClassNode();new ClassReader(bytes).accept(node,0);
  int changed=HopperFabricStorageInjector.standDownMigratedCallbacks(node);
  net.neobric.kernel.mixin.MixinNullableCompositeCallback.certify(node);
  net.neobric.kernel.mixin.MixinDecodeScopeAdapter.certify(node);if(changed==0)return bytes;
  ClassWriter writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);node.accept(writer);
  NeobricLog.info("[Neobric/Mixin] %s stands down %d older fallback(s) while the final source callback's contract holds; each asks at its call, so whichever is permitted owns the original operation",name,changed);
  return writer.toByteArray();
 }
}
