package us.crafties.allinone;

import net.minecraft.server.level.ServerPlayer;

public final class Loc {
    public String dim;
    public double x;
    public double y;
    public double z;
    public float yaw;
    public float pitch;

    /** Block coordinates as "x, y, z". */
    public String coords() {
        return (int) Math.floor(x) + ", " + (int) Math.floor(y) + ", " + (int) Math.floor(z);
    }

    public static Loc of(ServerPlayer player) {
        Loc loc = new Loc();
        loc.dim = Compat.dimensionId(Compat.level(player));
        loc.x = player.getX();
        loc.y = player.getY();
        loc.z = player.getZ();
        loc.yaw = player.getYRot();
        loc.pitch = player.getXRot();
        return loc;
    }
}
