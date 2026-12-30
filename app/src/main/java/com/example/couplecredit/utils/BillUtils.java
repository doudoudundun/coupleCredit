package com.example.couplecredit.utils;

import android.app.Dialog;
import android.content.Context;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.NumberPicker;
import android.widget.Spinner;
import android.widget.TextView;

import com.example.couplecredit.model.BillBean;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.R;
import com.example.couplecredit.utils.CategoryIconMapper;
import com.example.couplecredit.config.ApiConfigManager;

import androidx.appcompat.app.AlertDialog;

import java.util.Calendar;

public final class BillUtils {
    /**
     * 账单插入回调接口
     */
    public interface BillInsertCallback {
        void onInsertSuccess(long id);
        void onInsertError(String error);
        /** 弱网/断网时账单已进入本地幂等待同步队列。 */
        default void onQueuedOffline(String idempotencyKey) {
            onInsertError("网络不佳，已暂存到本地待同步队列");
        }
    }

    /**
     * 插入账单（新版本 - 自动获取当前用户信息）
     */
    public static void insertBill(Context context, String title, String type, double amount, String date, String time, int incomeType, String billOwner, BillInsertCallback callback) {
        insertBill(context, title, type, amount, date, time, incomeType, billOwner, null, callback);
    }

    public static void insertBill(Context context, String title, String type, double amount, String date, String time, int incomeType, String billOwner, Integer sharedPlanId, BillInsertCallback callback) {
        insertBill(context, title, type, amount, date, time, incomeType, billOwner, sharedPlanId, null, null, callback);
    }

    /** photos/receipts：账单图片（/uploads/... 相对路径），null = 不传 */
    public static void insertBill(Context context, String title, String type, double amount, String date, String time, int incomeType, String billOwner, Integer sharedPlanId, java.util.List<String> photos, java.util.List<String> receipts, BillInsertCallback callback) {
        if (context == null) {
            if (callback != null) {
                callback.onInsertError("页面状态异常，请重新进入记账页");
            }
            return;
        }

        if (!UserInfoManager.isUserLoggedIn(context)) {
            Log.e("Utils", "用户未登录，禁止记账");
            if (callback != null) {
                callback.onInsertError("请先登录后再记账");
            }
            return;
        }

        int userId = UserInfoManager.getCurrentUserId(context);
        if (userId < 0) {
            Log.e("Utils", "获取用户信息失败");
            if (callback != null) {
                callback.onInsertError("获取用户信息失败");
            }
            return;
        }

        com.example.couplecredit.api.AuthApiModels.CreateBillRequest request =
                new com.example.couplecredit.api.AuthApiModels.CreateBillRequest(
                        userId, billOwner, sharedPlanId, title, type, amount, date, time, incomeType, photos, receipts);
        request.idempotencyKey = OfflineBillOutbox.generateKey();

        AuthApiClient.createBillWithKey(context, request, new AuthApiClient.BillDetailedCallback() {
            @Override
            public void onSuccess(com.example.couplecredit.api.AuthApiModels.BillResponse response) {
                if (response == null || response.data == null) {
                    if (callback != null) {
                        callback.onInsertError("服务器未返回账单信息");
                    }
                    return;
                }

                if (callback != null) {
                    callback.onInsertSuccess(response.data.billId);
                }
            }

            @Override
            public void onError(com.example.couplecredit.api.ApiError error) {
                if (OfflineBillOutbox.isRetryableError(error)) {
                    String queuedKey = OfflineBillOutbox.enqueue(context, request);
                    if (queuedKey != null) {
                        Log.w("Utils", "弱网暂存离线账单成功 key=" + queuedKey);
                        if (callback != null) {
                            callback.onQueuedOffline(queuedKey);
                        }
                        return;
                    }
                }
                String message = error != null ? error.legacyMessage() : com.example.couplecredit.api.ApiError.DEFAULT_ERROR;
                Log.e("Utils", "账单插入失败: " + message);
                if (callback != null) {
                    callback.onInsertError(message);
                }
            }
        });
    }

    /**
     * 插入账单（兼容旧版本）
     * @deprecated 请使用新版本的insertBill方法
     */

    // 辅助方法已移除（JDBC路径不再使用）

    @Deprecated
    public static void insertBill(Context context,int userId, String title, String type, double amount, String date, String time, int incomeType) {
        insertBill(context, title, type, amount, date, time, incomeType, "自己", null);
    }

    public static int getUserId(String username){
        if(username.equals("自己")){
            return 1;
        }
        else if(username.equals("对方")){
            return 2;
        }
        else{
            return 3;
        }
    }

    /**
     * 把服务端返回的图片地址转成可加载的绝对地址。
     * /uploads/... 相对路径拼当前 baseUrl；已是 http(s) 的原样返回；空值返回 null。
     */
    public static String absoluteImageUrl(Context context, String url) {
        if (url == null || url.trim().isEmpty()) return null;
        String trimmed = url.trim();
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed;
        String base = ApiConfigManager.getBaseUrl(context);
        if (base.endsWith("/") && trimmed.startsWith("/")) {
            return base + trimmed.substring(1);
        }
        if (!base.endsWith("/") && !trimmed.startsWith("/")) {
            return base + "/" + trimmed;
        }
        return base + trimmed;
    }

    public interface DeleteBillCallback {
        void onDeleteSuccess(int rowsDeleted);
        void onDeleteError(String error);
    }

    public static void deleteBill(Context context, BillBean bill, DeleteBillCallback callback) {
        int userId = UserInfoManager.getCurrentUserId(context);
        if (userId < 0) {
            if (callback != null) callback.onDeleteError("用户未登录");
            return;
        }

        AuthApiClient.deleteBill(context, (int) bill.getBillId(), userId, new AuthApiClient.DeleteBillCallback() {
            @Override
            public void onSuccess() {
                if (callback != null) callback.onDeleteSuccess(1);
            }

            @Override
            public void onError(String message) {
                Log.e("Utils", "删除账单失败: " + message);
                if (callback != null) callback.onDeleteError(message);
            }
        });
    }


    public static void updateBill(Context context, BillBean bill, String newDate, double newFare, String newNoteContent, String newTime, UpdateBillCallback callback) {
        updateBill(context, bill, newDate, newFare, newNoteContent, newTime, null, (Integer) null, callback);
    }

    public static void updateBill(Context context, BillBean bill, String newDate, double newFare, String newNoteContent, String newTime, Integer isHelp, UpdateBillCallback callback) {
        updateBill(context, bill, newDate, newFare, newNoteContent, newTime, null, isHelp, callback);
    }

    public static void updateBill(Context context, BillBean bill, String newDate, double newFare, String newNoteContent, String newTime, String newCategory, Integer isHelp, UpdateBillCallback callback) {
        updateBill(context, bill, newDate, newFare, newNoteContent, newTime, newCategory, isHelp, null, null, callback);
    }

    /** Full editor call with an optional explicitly selected stable category ID. */
    public static void updateBill(Context context, BillBean bill, String newDate, double newFare,
            String newNoteContent, String newTime, String newCategory, String categoryId,
            UpdateBillCallback callback) {
        updateBill(context, bill, newDate, newFare, newNoteContent, newTime, newCategory,
                null, null, null, categoryId, callback);
    }

    /**
     * photos/receipts 语义：null = 不传（服务端保留原图），空数组 = 清空，非空 = 整体替换。
     */
    public static void updateBill(Context context, BillBean bill, String newDate, double newFare, String newNoteContent, String newTime, String newCategory, Integer isHelp, java.util.List<String> photos, java.util.List<String> receipts, UpdateBillCallback callback) {
        updateBill(context, bill, newDate, newFare, newNoteContent, newTime, newCategory,
                isHelp, photos, receipts, null, callback);
    }

    /** Full edit plus an explicitly selected stable category ID; null keeps the existing assignment. */
    public static void updateBill(Context context, BillBean bill, String newDate, double newFare,
            String newNoteContent, String newTime, String newCategory, Integer isHelp,
            java.util.List<String> photos, java.util.List<String> receipts, String categoryId,
            UpdateBillCallback callback) {
        String titleToUpdate = (newNoteContent == null || newNoteContent.trim().isEmpty()) ? bill.getCategoryName() : newNoteContent;
        String categoryToUpdate = (newCategory == null || newCategory.trim().isEmpty()) ? bill.getCategoryName() : newCategory;
        int userId = UserInfoManager.getCurrentUserId(context);
        if (userId < 0) {
            if (callback != null) {
                callback.onUpdateError("用户未登录");
            }
            return;
        }

        Integer incomeType = bill.getIncomeType();
        AuthApiClient.updateBill(context, (int) bill.getBillId(), userId, titleToUpdate,
                categoryToUpdate, newFare, newDate, newTime, incomeType, photos, receipts,
                categoryId, new AuthApiClient.UpdateBillCallback() {
            @Override
            public void onSuccess() {
                if (callback != null) {
                    callback.onUpdateSuccess(1);
                }
            }

            @Override
            public void onError(String message) {
                Log.e("Utils", "更新账单失败: " + message);
                if (callback != null) {
                    callback.onUpdateError(message);
                }
            }
        });
    }

    /** Category-only edit. It intentionally omits amount, owner, photos, receipts and plan fields. */
    public static void updateBillCategory(Context context, BillBean bill, String categoryId,
                                          UpdateBillCallback callback) {
        int userId = UserInfoManager.getCurrentUserId(context);
        if (userId < 0) {
            if (callback != null) callback.onUpdateError("用户未登录");
            return;
        }
        AuthApiClient.updateBillCategory(context, (int) bill.getBillId(), categoryId,
                new AuthApiClient.UpdateBillCallback() {
                    @Override public void onSuccess() {
                        if (callback != null) callback.onUpdateSuccess(1);
                    }
                    @Override public void onError(String message) {
                        if (callback != null) callback.onUpdateError(message);
                    }
                });
    }

    public interface DatePickerCallback {
        void onDateSelected(String formattedDate);

    }

    public static void showDatePicker(Context context, String dateString, DatePickerCallback callback) {
        Calendar selectedDate = Calendar.getInstance();
        int year = selectedDate.get(Calendar.YEAR);
        int month = selectedDate.get(Calendar.MONTH);
        int day = selectedDate.get(Calendar.DAY_OF_MONTH);

        if (dateString != null && !dateString.isEmpty()) {
            try {
                String[] dateParts = dateString.split("-");
                if (dateParts.length == 3) {
                    year = Integer.parseInt(dateParts[0]);
                    month = Integer.parseInt(dateParts[1]) - 1;
                    day = Integer.parseInt(dateParts[2]);
                }
            } catch (Exception e) {
            }
        }

        android.widget.DatePicker datePicker = new android.widget.DatePicker(context);
        datePicker.init(year, month, day, null);

        android.app.AlertDialog dateDialog = new android.app.AlertDialog.Builder(context)
                .setTitle("选择日期")
                .setView(datePicker)
                .setPositiveButton("确定", (dialog, which) -> {
                    int selectedYear = datePicker.getYear();
                    int selectedMonth = datePicker.getMonth();
                    int selectedDay = datePicker.getDayOfMonth();

                    String formattedDate = String.format("%04d-%02d-%02d", selectedYear, selectedMonth + 1, selectedDay);
                    if (callback != null) {
                        callback.onDateSelected(formattedDate);
                    }
                })
                .setNegativeButton("取消", (dialog, which) -> dialog.dismiss())
                .create();
        DialogHelper.showLiquid(dateDialog);
    }
    public interface MonthPickerCallback{
        void onMonthSelected(int year, int month);
    }
    public static void showDatePickerDialog(Context context, int currentYear, int currentMonth, MonthPickerCallback callback) {
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_date_picker);

        NumberPicker yearPicker = dialog.findViewById(R.id.np_year);
        NumberPicker monthPicker = dialog.findViewById(R.id.np_month);
        TextView tvCancel = dialog.findViewById(R.id.tv_cancel);
        TextView tvConfirm = dialog.findViewById(R.id.tv_confirm);

        yearPicker.setMinValue(2020);
        yearPicker.setMaxValue(2080);
        yearPicker.setValue(currentYear);

        String[] monthDisplayValues = {"01", "02", "03", "04", "05", "06",
                "07", "08", "09", "10", "11", "12"};
        monthPicker.setMinValue(1);
        monthPicker.setMaxValue(12);
        monthPicker.setDisplayedValues(monthDisplayValues);
        monthPicker.setValue(currentMonth);

        tvCancel.setOnClickListener(v -> dialog.dismiss());

        tvConfirm.setOnClickListener(v -> {
            int year = yearPicker.getValue();
            int month = monthPicker.getValue();
            callback.onMonthSelected(year, month);
            dialog.dismiss();
        });

        DialogHelper.showWideDialog(dialog, context, 0.85f, DialogHelper.RIPPLE_EMERALD);
    }


    public interface UpdateBillCallback {
        void onUpdateSuccess(int rowsAffected);
        void onUpdateError(String error);
    }

    public static void enterEditMode(Context context, AlertDialog mDialog, TextView tvDate, TextView tvFare, TextView tvNoteContent,
                                     EditText etFare, EditText etNoteContent,
                                     Button btnEdit, Button btnDelete, ImageButton btnConfirm, ImageButton btnCancel){
        enterEditMode(context, mDialog, tvDate, tvFare, tvNoteContent, etFare, etNoteContent, btnEdit, btnDelete, btnConfirm, btnCancel, null, null);
    }

    public static void enterEditMode(Context context, AlertDialog mDialog, TextView tvDate, TextView tvFare, TextView tvNoteContent,
                                     EditText etFare, EditText etNoteContent,
                                     Button btnEdit, Button btnDelete, ImageButton btnConfirm, ImageButton btnCancel,
                                     TextView tvCategoryName, Spinner spinnerCategory) {
        if (tvDate != null) tvDate.setOnClickListener(v -> {
            BillUtils.showDatePicker(context, tvDate.getText().toString(),
                    formattedDate -> tvDate.setText(formattedDate));
        });
        if (tvFare != null) tvFare.setVisibility(View.GONE);
        if (tvNoteContent != null) tvNoteContent.setVisibility(View.GONE);
        if (tvCategoryName != null) tvCategoryName.setVisibility(View.GONE);

        if (etFare != null) etFare.setVisibility(View.VISIBLE);
        // 让备注卡片父容器可见，然后显示编辑框
        if (etNoteContent != null) {
            if (etNoteContent.getParent() instanceof View) {
                ((View) etNoteContent.getParent()).setVisibility(View.VISIBLE);
            }
            etNoteContent.setVisibility(View.VISIBLE);
        }
        if (spinnerCategory != null) spinnerCategory.setVisibility(View.VISIBLE);

        if (btnEdit != null) btnEdit.setVisibility(View.GONE);
        if (btnDelete != null) btnDelete.setVisibility(View.GONE);
        if (btnConfirm != null) btnConfirm.setVisibility(View.VISIBLE);
        if (btnCancel != null) btnCancel.setVisibility(View.VISIBLE);
        mDialog.setTitle("修改账单");
    }

    public static void exitEditMode(AlertDialog mDialog, TextView tvDate, TextView tvFare, TextView tvNoteContent,
                              EditText etFare, EditText etNoteContent,
                              Button btnEdit, Button btnDelete, ImageButton btnConfirm, ImageButton btnCancel) {
        exitEditMode(mDialog, tvDate, tvFare, tvNoteContent, etFare, etNoteContent, btnEdit, btnDelete, btnConfirm, btnCancel, null, null, null);
    }

    public static void exitEditMode(AlertDialog mDialog, TextView tvDate, TextView tvFare, TextView tvNoteContent,
                              EditText etFare, EditText etNoteContent,
                              Button btnEdit, Button btnDelete, ImageButton btnConfirm, ImageButton btnCancel,
                              TextView tvCategoryName, Spinner spinnerCategory, String incomeTypeLabel) {
        if (tvFare != null && etFare != null) {
            String fareText = etFare.getText().toString();
            if (!fareText.startsWith("￥")) {
                tvFare.setText("￥" + fareText);
            } else {
                tvFare.setText(fareText);
            }
        }
        if (tvNoteContent != null && etNoteContent != null) {
            String noteText = etNoteContent.getText().toString().trim();
            tvNoteContent.setText(noteText);
            // 备注为空时隐藏备注卡片父容器
            if (etNoteContent.getParent() instanceof View) {
                ((View) etNoteContent.getParent()).setVisibility(
                        noteText.isEmpty() ? View.GONE : View.VISIBLE);
            }
        }
        if (tvCategoryName != null && spinnerCategory != null && spinnerCategory.getSelectedItem() != null) {
            Object selected = spinnerCategory.getSelectedItem();
            boolean keepCurrent = selected instanceof com.example.couplecredit.api.BillCategoryAssignments.Option
                    && ((com.example.couplecredit.api.BillCategoryAssignments.Option) selected).keepCurrent;
            if (!keepCurrent) {
                String label = (incomeTypeLabel != null ? incomeTypeLabel : "") + "-" + selected;
                tvCategoryName.setText(label);
            }
        }

        if (tvDate != null) tvDate.setVisibility(View.VISIBLE);
        if (tvFare != null) tvFare.setVisibility(View.VISIBLE);
        if (tvNoteContent != null) tvNoteContent.setVisibility(View.VISIBLE);
        if (tvCategoryName != null) tvCategoryName.setVisibility(View.VISIBLE);

        if (etFare != null) etFare.setVisibility(View.GONE);
        if (etNoteContent != null) etNoteContent.setVisibility(View.GONE);
        if (spinnerCategory != null) spinnerCategory.setVisibility(View.GONE);

        if (btnEdit != null) btnEdit.setVisibility(View.VISIBLE);
        if (btnDelete != null) btnDelete.setVisibility(View.VISIBLE);
        if (btnConfirm != null) btnConfirm.setVisibility(View.GONE);
        if (btnCancel != null) btnCancel.setVisibility(View.GONE);
        mDialog.setTitle("账单详情");
    }
}
