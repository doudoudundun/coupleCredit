package com.example.couplecredit.featurehub;

import java.util.HashMap;
import java.util.Map;

public final class LayoutRepository {
    private static final String PREVIOUS_SUFFIX = ".previous";
    private static final String RAW_BACKUP_SUFFIX = ".raw-backup";
    private static final String V1_BACKUP_SUFFIX = ".v1-backup";

    private final LayoutStore store;
    private final Map<String, FeatureLayout> lastValidByKey = new HashMap<>();
    private String lastLoadIssue;
    private String lastSaveIssue;

    public LayoutRepository(LayoutStore store) {
        if (store == null) throw new IllegalArgumentException("store == null");
        this.store = store;
    }

    public synchronized FeatureLayout load(LayoutIdentity identity) {
        String key = identity.getStorageKey();
        lastLoadIssue = null;
        lastSaveIssue = null;
        String raw;
        try {
            raw = store.read(key);
        } catch (RuntimeException error) {
            raw = null;
            lastLoadIssue = "布局读取失败，已使用上一有效配置";
        }

        if (raw != null) {
            try {
                FeatureLayout current = LayoutCodec.decode(raw);
                if (LayoutCodec.requiresV1Migration(raw) && !persistV1Migration(key, raw, current)) {
                    lastLoadIssue = "旧布局已临时转换，但原文备份或迁移写入未完成；原配置仍保留";
                }
                String currentJson = LayoutCodec.encode(current);
                lastValidByKey.put(key, current.deepCopy());
                String backupIssue = null;
                try {
                    if (!currentJson.equals(store.read(key + PREVIOUS_SUFFIX))
                            && !store.write(key + PREVIOUS_SUFFIX, currentJson)) {
                        backupIssue = "当前布局可用，但上一有效配置的备份写入未确认";
                    }
                } catch (RuntimeException error) {
                    backupIssue = "当前布局可用，但上一有效配置的备份写入失败";
                }
                if (lastLoadIssue == null) lastLoadIssue = backupIssue;
                return current;
            } catch (LayoutFormatException error) {
                lastLoadIssue = "布局配置无效，原文已保留；当前使用上一有效配置";
                if (!preserveRawBackup(key, raw)) {
                    lastLoadIssue = "布局配置无效，且原始备份写入失败；当前未覆盖原配置";
                }
            }
        }

        FeatureLayout previous = readPrevious(key);
        if (previous != null) {
            lastValidByKey.put(key, previous.deepCopy());
            return previous;
        }
        FeatureLayout cached = lastValidByKey.get(key);
        if (cached != null) return cached.deepCopy();

        FeatureLayout defaults = FeatureLayout.createDefault();
        lastValidByKey.put(key, defaults.deepCopy());
        return defaults;
    }

    private boolean persistV1Migration(String key, String raw, FeatureLayout migrated) {
        if (!preserveV1RawBackup(key, raw)) return false;
        try {
            if (!store.write(key, LayoutCodec.encode(migrated))) {
                restoreCurrent(key, raw);
                return false;
            }
            return true;
        } catch (LayoutFormatException | RuntimeException error) {
            restoreCurrent(key, raw);
            return false;
        }
    }

    private boolean preserveV1RawBackup(String key, String raw) {
        try {
            String backupKey = key + V1_BACKUP_SUFFIX;
            return store.read(backupKey) != null || store.write(backupKey, raw);
        } catch (RuntimeException error) {
            return false;
        }
    }

    public synchronized FeatureLayout save(LayoutIdentity identity, FeatureLayout layout) {
        String key = identity.getStorageKey();
        lastLoadIssue = null;
        lastSaveIssue = null;
        final FeatureLayout candidate;
        try {
            candidate = LayoutCodec.validateAndNormalize(layout);
        } catch (LayoutFormatException error) {
            lastSaveIssue = error.getMessage();
            return null;
        }

        String currentRaw;
        try {
            currentRaw = store.read(key);
        } catch (RuntimeException error) {
            lastSaveIssue = "无法读取现有布局，保存已取消";
            return null;
        }

        FeatureLayout current = decodeOrNull(currentRaw);
        if (currentRaw != null && current == null && !preserveRawBackup(key, currentRaw)) {
            lastSaveIssue = "原布局无法解析且备份失败，保存已取消";
            return null;
        }
        if (currentRaw != null && current != null && LayoutCodec.requiresV1Migration(currentRaw)
                && !preserveV1RawBackup(key, currentRaw)) {
            lastSaveIssue = "旧布局原文备份失败，保存已取消";
            return null;
        }

        FeatureLayout previous = current;
        if (previous == null) previous = lastValidByKey.get(key);
        if (previous == null) previous = readPrevious(key);
        if (previous == null) previous = FeatureLayout.createDefault();

        candidate.setRevision(Math.max(candidate.getRevision(), previous.getRevision() + 1));
        final String newJson;
        final String previousJson;
        try {
            newJson = LayoutCodec.encode(candidate);
            previousJson = LayoutCodec.encode(previous);
        } catch (LayoutFormatException error) {
            lastSaveIssue = "布局校验失败，保存已取消";
            return null;
        }

        try {
            if (!store.write(key + PREVIOUS_SUFFIX, previousJson)) {
                lastSaveIssue = "上一有效布局写入失败，保存已取消";
                return null;
            }
            if (!store.write(key, newJson)) {
                restoreCurrent(key, currentRaw);
                lastSaveIssue = "布局写入未确认，继续保留上一有效配置";
                return null;
            }
        } catch (RuntimeException error) {
            restoreCurrent(key, currentRaw);
            lastSaveIssue = "布局写入失败，继续保留上一有效配置";
            return null;
        }

        FeatureLayout saved = decodeOrNull(newJson);
        if (saved == null) {
            restoreCurrent(key, currentRaw);
            lastSaveIssue = "布局回读校验失败，继续保留上一有效配置";
            return null;
        }
        lastValidByKey.put(key, saved.deepCopy());
        return saved;
    }

    public synchronized String getLastLoadIssue() {
        return lastLoadIssue;
    }

    public synchronized String getLastSaveIssue() {
        return lastSaveIssue;
    }

    /**
     * 只改底部四个常用槽位，其余布局原样保留。
     *
     * <p>底部导航栏的编辑态（拖拽换位 / 移出 / 补位）走这条通道，避免把整份草稿搬来搬去。
     *
     * @param slots 长度必须是 {@link FeatureLayout#BOTTOM_SLOT_COUNT}，空槽为 null
     * @return 保存后的布局；失败返回 null，原因见 {@link #getLastSaveIssue()}
     */
    public synchronized FeatureLayout saveBottomSlots(LayoutIdentity identity,
                                                      java.util.List<String> slots) {
        if (slots == null || slots.size() != FeatureLayout.BOTTOM_SLOT_COUNT) {
            lastSaveIssue = "常用底栏必须包含四个槽位";
            return null;
        }
        FeatureLayout base = load(identity);
        FeatureLayout candidate = base.deepCopy();
        candidate.setBottomSlots(slots);
        return save(identity, candidate);
    }

    private FeatureLayout readPrevious(String key) {
        try {
            FeatureLayout previous = LayoutCodec.decode(store.read(key + PREVIOUS_SUFFIX));
            return previous;
        } catch (LayoutFormatException | RuntimeException error) {
            return null;
        }
    }

    private FeatureLayout decodeOrNull(String raw) {
        try {
            return LayoutCodec.decode(raw);
        } catch (LayoutFormatException error) {
            return null;
        }
    }

    private boolean preserveRawBackup(String key, String raw) {
        String backupKey = key + RAW_BACKUP_SUFFIX;
        try {
            String existing = store.read(backupKey);
            if (existing != null) return true;
            return store.write(backupKey, raw);
        } catch (RuntimeException error) {
            return false;
        }
    }

    private void restoreCurrent(String key, String originalRaw) {
        try {
            if (originalRaw == null) {
                store.remove(key);
            } else {
                store.write(key, originalRaw);
            }
        } catch (RuntimeException ignored) {
        }
    }
}
