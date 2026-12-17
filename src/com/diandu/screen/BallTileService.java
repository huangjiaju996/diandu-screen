package com.diandu.screen;

import android.graphics.drawable.Icon;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/** 控制中心（快捷设置）里的那个开关。 */
public class BallTileService extends TileService {

    @Override
    public void onStartListening() {
        super.onStartListening();
        refresh();
    }

    @Override
    public void onClick() {
        super.onClick();
        Prefs p = new Prefs(this);
        p.setShowBall(!p.showBall());
        ReadService svc = ReadService.get();
        if (svc != null) {
            svc.applySettings();
        } else {
            Toast.makeText(this,
                    p.showBall() ? "已开启悬浮球（无障碍服务未运行，暂时看不到）" : "已关闭悬浮球",
                    Toast.LENGTH_SHORT).show();
        }
        refresh();
    }

    private void refresh() {
        try {
            Tile t = getQsTile();
            if (t == null) {
                return;
            }
            // 状态文字是系统根据磁贴状态自己加的（"已隐藏/已开启"）。
            // 这里固定成 ACTIVE，系统就不会再在名字下面补一行状态字。
            t.setState(Tile.STATE_ACTIVE);
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                try {
                    t.setStateDescription("");
                } catch (Exception ignored) {
                }
            }
            boolean on = new Prefs(this).showBall();
            t.setIcon(Icon.createWithResource(this,
                    on ? R.drawable.ic_ball_read : R.drawable.ic_ball_muted));
            t.setLabel("朗读悬浮");
            t.updateTile();
        } catch (Exception ignored) {
        }
    }
}
