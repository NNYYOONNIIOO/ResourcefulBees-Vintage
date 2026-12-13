package rb26.nether.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import rb26.nether.NetherNestTrace;

@Mixin(WorldGenRegion.class)
abstract class NetherRegionObserver {
    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At("RETURN"), remap = false, require = 1)
    private void rb26Nether$observeSuccessfulWrite(BlockPos pos, BlockState state, int flags, int limit, CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ()) NetherNestTrace.afterWrite((WorldGenRegion) (Object) this, pos, state);
    }

    @Inject(method = "getBlockEntity(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/entity/BlockEntity;",
            at = @At("RETURN"), remap = false, require = 1)
    private void rb26Nether$observeNativeEntity(BlockPos pos, CallbackInfoReturnable<BlockEntity> result) {
        NetherNestTrace.afterEntityRead((WorldGenRegion) (Object) this, pos, result.getReturnValue());
    }
}
