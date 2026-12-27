package com.example.couplecredit.activity;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;

import com.example.couplecredit.R;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

/**
 * v0.2 共同目标创建/编辑（空壳）：目标名/目标金额/目标日期表单骨架。
 * 暂不接入任何页面入口。
 */
public class GoalEditActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_goal_edit);
        SystemBarUtils.apply(this, findViewById(R.id.goal_edit_root), true);

        View btnBack = findViewById(R.id.btn_goal_edit_back);
        if (btnBack != null) {
            LiquidWaterRippleDrawable.attachTapRipple(btnBack, 19f, 0xFF07C160);
            btnBack.setOnClickListener(v -> finish());
        }
        Button btnPickDate = findViewById(R.id.btn_pick_target_date);
        Button btnSaveGoal = findViewById(R.id.btn_save_goal);
        LiquidWaterRippleDrawable.attachTapRipple(btnPickDate, 999f, 0xFF07C160);

        btnPickDate.setOnClickListener(v -> showWip());
        btnSaveGoal.setOnClickListener(v -> showWip());
    }

    private void showWip() {
        Toast.makeText(this, "v0.2 功能开发中，敬请期待", Toast.LENGTH_SHORT).show();
    }
}
