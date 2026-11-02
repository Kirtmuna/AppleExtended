package jp.apple.appleextended.train.render;

import jp.ngt.rtm.entity.train.EntityTrainBase;
import jp.ngt.rtm.entity.train.util.TrainState.TrainStateType;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
public final class TrainBeamState {
    private TrainBeamState() {
    }

    public static boolean isHigh(EntityTrainBase train) {
        return train.getVehicleState(TrainStateType.HighBeam) != 0;
    }
    
    public static boolean toggleHigh(EntityTrainBase train) {
        boolean next = !isHigh(train);
        train.syncVehicleState(TrainStateType.HighBeam, (byte) (next ? 1 : 0));
        return next;
    }

    public static boolean isOn(EntityTrainBase train) {
        return train.getVehicleState(TrainStateType.FrontLight) != 0;
    }
    
    public static boolean toggleOn(EntityTrainBase train) {
        boolean next = !isOn(train);
        train.syncVehicleState(TrainStateType.FrontLight, (byte) (next ? 1 : 0));
        return next;
    }
}
