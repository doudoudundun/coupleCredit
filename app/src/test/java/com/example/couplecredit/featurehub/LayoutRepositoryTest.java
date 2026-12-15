package com.example.couplecredit.featurehub;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.example.couplecredit.navigation.FeatureDef;
import com.example.couplecredit.navigation.FeatureRegistry;
import com.google.gson.Gson;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class LayoutRepositoryTest {
    @Test
    public void failedCurrentWriteRestoresAndReturnsPreviousValidLayout() throws Exception {
        FakeStore store = new FakeStore();
        LayoutIdentity identity = LayoutIdentity.forAccount("https://api.example.com", 7);
        String key = identity.getStorageKey();
        String original = LayoutCodec.encode(FeatureLayout.createDefault());
        store.values.put(key, original);
        LayoutRepository repository = new LayoutRepository(store);
        FeatureLayout loaded = repository.load(identity);
        FeatureLayout candidate = new LayoutEditor(loaded).createSave();
        store.failures.put(key, 1);
        store.mutateOnFailure = true;

        assertNull(repository.save(identity, candidate));
        assertNotNull(repository.getLastSaveIssue());
        assertEquals(original, store.values.get(key));
        assertEquals(loaded.getRevision(), repository.load(identity).getRevision());
        assertNull(repository.getLastLoadIssue());
    }

    @Test
    public void failedPreviousBackupWriteDoesNotReplaceCurrent() throws Exception {
        FakeStore store = new FakeStore();
        LayoutIdentity identity = LayoutIdentity.guest("https://api.example.com");
        String key = identity.getStorageKey();
        String original = LayoutCodec.encode(FeatureLayout.createDefault());
        store.values.put(key, original);
        LayoutRepository repository = new LayoutRepository(store);
        FeatureLayout candidate = new LayoutEditor(repository.load(identity)).createSave();
        store.failures.put(key + ".previous", 1);

        assertNull(repository.save(identity, candidate));
        assertEquals(original, store.values.get(key));
    }

    @Test
    public void corruptJsonKeepsRawBackupAndUsesPreviousWithoutOverwritingDamage() throws Exception {
        FakeStore store = new FakeStore();
        LayoutIdentity identity = LayoutIdentity.forAccount("https://api.example.com", 11);
        String key = identity.getStorageKey();
        FeatureLayout previous = FeatureLayout.createDefault();
        store.values.put(key, "{broken");
        store.values.put(key + ".previous", LayoutCodec.encode(previous));
        LayoutRepository repository = new LayoutRepository(store);

        FeatureLayout recovered = repository.load(identity);
        assertEquals(previous.getRevision(), recovered.getRevision());
        assertEquals("{broken", store.values.get(key + ".raw-backup"));
        assertEquals("{broken", store.values.get(key));
        assertNotNull(repository.getLastLoadIssue());
    }

    @Test
    public void unknownVersionIsNotSilentlyMigratedOrDeleted() throws Exception {
        FakeStore store = new FakeStore();
        LayoutIdentity identity = LayoutIdentity.guest("https://api.example.com");
        String key = identity.getStorageKey();
        store.values.put(key, "{\"schemaVersion\":88,\"groups\":[],\"cards\":[]}");
        LayoutRepository repository = new LayoutRepository(store);

        FeatureLayout recovered = repository.load(identity);
        assertEquals(FeatureLayout.defaultBottomSlots(), recovered.getBottomSlots());
        assertEquals(store.values.get(key), store.values.get(key + ".raw-backup"));
        assertTrue(store.values.get(key).contains("88"));
    }

    @Test
    public void accountGuestAndServerKeysAreIsolatedAndContainNoServerUrl() {
        LayoutIdentity account = LayoutIdentity.forAccount("https://private.example.com/base", 7);
        LayoutIdentity otherAccount = LayoutIdentity.forAccount("https://private.example.com/base", 8);
        LayoutIdentity sameAccountOtherServer = LayoutIdentity.forAccount("https://other.example.com", 7);
        LayoutIdentity guest = LayoutIdentity.guest("https://private.example.com/base");
        assertNotEquals(account.getStorageKey(), otherAccount.getStorageKey());
        assertNotEquals(account.getStorageKey(), sameAccountOtherServer.getStorageKey());
        assertNotEquals(account.getStorageKey(), guest.getStorageKey());
        assertFalse(account.getStorageKey().contains("https"));
        assertFalse(account.getStorageKey().contains("private.example.com"));
        assertFalse(account.getStorageKey().contains("token"));
        assertTrue(account.getStorageKey().contains("user-7"));
        assertTrue(guest.getStorageKey().contains("guest"));
        assertEquals(16, account.getServerDigest().length());
    }

    @Test
    public void storageNamespaceDoesNotAdvanceWithPayloadSchema() {
        assertTrue(FeatureLayout.CURRENT_SCHEMA_VERSION > 1);
        assertTrue(LayoutIdentity.guest("https://api.example.com")
                .getStorageKey().startsWith("v1."));
    }

    @Test
    public void savedPreferencesDoNotCrossGuestAccountsOrServers() {
        FakeStore store = new FakeStore();
        LayoutRepository repository = new LayoutRepository(store);
        LayoutIdentity guest = LayoutIdentity.guest("https://one.example.com");
        LayoutIdentity account = LayoutIdentity.forAccount("https://one.example.com", 7);
        LayoutIdentity otherServer = LayoutIdentity.forAccount("https://two.example.com", 7);

        LayoutEditor guestEditor = new LayoutEditor(FeatureLayout.createDefault());
        guestEditor.setVisible(FeatureRegistry.BILLS_HOME, false);
        assertNotNull(repository.save(guest, guestEditor.createSave()));
        LayoutEditor accountEditor = new LayoutEditor(FeatureLayout.createDefault());
        accountEditor.setVisible(FeatureRegistry.INVENTORY_HOME, false);
        assertNotNull(repository.save(account, accountEditor.createSave()));

        assertFalse(findCard(repository.load(guest), FeatureRegistry.BILLS_HOME).isVisible());
        assertTrue(findCard(repository.load(account), FeatureRegistry.BILLS_HOME).isVisible());
        assertFalse(findCard(repository.load(account), FeatureRegistry.INVENTORY_HOME).isVisible());
        assertTrue(findCard(repository.load(otherServer), FeatureRegistry.INVENTORY_HOME).isVisible());
    }

    @Test
    public void successfulLoadRefreshesPreviousBackupForLaterProcess() throws Exception {
        FakeStore store = new FakeStore();
        LayoutIdentity identity = LayoutIdentity.forAccount("https://api.example.com", 19);
        String key = identity.getStorageKey();
        String valid = LayoutCodec.encode(FeatureLayout.createDefault());
        store.values.put(key, valid);
        LayoutRepository firstProcess = new LayoutRepository(store);
        firstProcess.load(identity);
        assertEquals(valid, store.values.get(key + ".previous"));

        store.values.put(key, "not-json");
        FeatureLayout recovered = new LayoutRepository(store).load(identity);
        assertEquals(FeatureLayout.defaultBottomSlots(), recovered.getBottomSlots());
        assertEquals(valid, store.values.get(key + ".previous"));
        assertEquals("not-json", store.values.get(key + ".raw-backup"));
    }

    @Test
    public void defaultFourSlotsKeepConfiguredOrder() {
        assertEquals(FeatureLayout.BOTTOM_SLOT_COUNT,
                FeatureLayout.createDefault().getBottomSlots().size());
        assertEquals(Arrays.asList(
                FeatureRegistry.BILLS_HOME,
                FeatureRegistry.INVENTORY_HOME,
                FeatureRegistry.TODOS_HOME,
                FeatureRegistry.PROFILE_HOME),
                FeatureLayout.createDefault().getBottomSlots());
    }

    @Test
    public void schema1DefaultMigrationPersistsCompactLayoutAndRawBackup() throws Exception {
        FakeStore store = new FakeStore();
        LayoutIdentity identity = LayoutIdentity.forAccount("https://api.example.com", 21);
        String key = identity.getStorageKey();
        String v1 = v1Json(v1Layout(v1DefaultSlots()));
        store.values.put(key, v1);
        LayoutRepository repository = new LayoutRepository(store);

        FeatureLayout migrated = repository.load(identity);

        assertNull(repository.getLastLoadIssue());
        assertEquals(FeatureLayout.defaultBottomSlots(), migrated.getBottomSlots());
        assertEquals(FeatureRegistry.panelFeatures().size(), migrated.getCards().size());
        assertEquals(v1, store.values.get(key + ".v1-backup"));
        FeatureLayout persisted = LayoutCodec.decode(store.values.get(key));
        assertEquals(FeatureLayout.CURRENT_SCHEMA_VERSION, persisted.getSchemaVersion());
        assertEquals(migrated.getBottomSlots(), persisted.getBottomSlots());

        FeatureLayout second = repository.load(identity);
        assertEquals(LayoutCodec.encode(migrated), LayoutCodec.encode(second));
        assertEquals(v1, store.values.get(key + ".v1-backup"));
    }

    @Test
    public void schema1CustomMigrationPersistsGroupsOrderSizesAndHiddenCards() throws Exception {
        FakeStore store = new FakeStore();
        LayoutIdentity identity = LayoutIdentity.guest("https://api.example.com");
        String key = identity.getStorageKey();
        List<String> slots = Arrays.asList(FeatureRegistry.TODOS_HOME, FeatureRegistry.BILLS_HOME,
                FeatureRegistry.RECIPES_HOME, FeatureRegistry.EATOUT_HOME, FeatureRegistry.INVENTORY_HOME);
        FeatureLayout v1 = v1Layout(slots);
        card(v1, FeatureRegistry.BILLS_REPORT).setSize(CardSize.L);
        card(v1, FeatureRegistry.VAULT_HOME).setVisible(false);
        card(v1, FeatureRegistry.TODOS_HOME).setGroupId("custom-1");
        v1.groupsInternal().add(new LayoutGroup("custom-1", "我的常用", v1.getGroups().size()));
        String raw = v1Json(v1);
        store.values.put(key, raw);
        LayoutRepository repository = new LayoutRepository(store);

        FeatureLayout migrated = repository.load(identity);

        assertNull(repository.getLastLoadIssue());
        assertEquals(Arrays.asList(FeatureRegistry.TODOS_HOME, FeatureRegistry.BILLS_HOME,
                FeatureRegistry.EATOUT_HOME, FeatureRegistry.INVENTORY_HOME),
                migrated.getBottomSlots());
        assertEquals(FeatureRegistry.all().size(), migrated.getCards().size());
        assertEquals(CardSize.L, card(migrated, FeatureRegistry.BILLS_REPORT).getSize());
        assertFalse(card(migrated, FeatureRegistry.VAULT_HOME).isVisible());
        assertEquals("custom-1", card(migrated, FeatureRegistry.TODOS_HOME).getGroupId());
        assertEquals(raw, store.values.get(key + ".v1-backup"));
        FeatureLayout persisted = LayoutCodec.decode(store.values.get(key));
        assertEquals(CardSize.L, card(persisted, FeatureRegistry.BILLS_REPORT).getSize());
        assertFalse(card(persisted, FeatureRegistry.VAULT_HOME).isVisible());
        assertEquals("custom-1", card(persisted, FeatureRegistry.TODOS_HOME).getGroupId());
    }

    @Test
    public void schema1BackupFailureKeepsOriginalAndRetrySucceeds() throws Exception {
        FakeStore store = new FakeStore();
        LayoutIdentity identity = LayoutIdentity.forAccount("https://api.example.com", 23);
        String key = identity.getStorageKey();
        String v1 = v1Json(v1Layout(v1DefaultSlots()));
        store.values.put(key, v1);
        LayoutRepository repository = new LayoutRepository(store);
        store.failures.put(key + ".v1-backup", 1);

        FeatureLayout migrated = repository.load(identity);

        assertNotNull(repository.getLastLoadIssue());
        assertEquals("original schema1 config must stay untouched", v1, store.values.get(key));
        assertFalse(store.values.containsKey(key + ".v1-backup"));

        FeatureLayout retried = repository.load(identity);
        assertNull(repository.getLastLoadIssue());
        assertEquals(LayoutCodec.encode(migrated), LayoutCodec.encode(retried));
        assertEquals(v1, store.values.get(key + ".v1-backup"));
        assertEquals(FeatureLayout.CURRENT_SCHEMA_VERSION,
                LayoutCodec.decode(store.values.get(key)).getSchemaVersion());
    }

    @Test
    public void saveSchema1RequiresRawBackupBeforeOverwriting() throws Exception {
        FakeStore store = new FakeStore();
        LayoutIdentity identity = LayoutIdentity.guest("https://api.example.com");
        String key = identity.getStorageKey();
        String raw = v1Json(v1Layout(v1DefaultSlots()));
        store.values.put(key, raw);
        LayoutRepository repository = new LayoutRepository(store);
        FeatureLayout candidate = new LayoutEditor(FeatureLayout.createDefault()).createSave();
        store.failures.put(key + ".v1-backup", 1);

        assertNull(repository.save(identity, candidate));
        assertNotNull(repository.getLastSaveIssue());
        assertEquals(raw, store.values.get(key));

        assertNotNull(repository.save(identity, candidate));
        assertEquals(raw, store.values.get(key + ".v1-backup"));
        assertEquals(FeatureLayout.CURRENT_SCHEMA_VERSION,
                LayoutCodec.decode(store.values.get(key)).getSchemaVersion());
    }

    @Test
    public void schema1WriteFailureRestoresOriginalAndRetrySucceeds() throws Exception {
        FakeStore store = new FakeStore();
        LayoutIdentity identity = LayoutIdentity.guest("https://api.example.com");
        String key = identity.getStorageKey();
        String v1 = v1Json(v1Layout(v1DefaultSlots()));
        store.values.put(key, v1);
        LayoutRepository repository = new LayoutRepository(store);
        store.failures.put(key, 1);
        store.mutateOnFailure = true;

        FeatureLayout migrated = repository.load(identity);

        assertNotNull(repository.getLastLoadIssue());
        assertEquals("partially written migration must be rolled back", v1, store.values.get(key));
        assertEquals(v1, store.values.get(key + ".v1-backup"));

        store.mutateOnFailure = false;
        FeatureLayout retried = repository.load(identity);
        assertNull(repository.getLastLoadIssue());
        assertEquals(LayoutCodec.encode(migrated), LayoutCodec.encode(retried));
        assertEquals(FeatureLayout.defaultBottomSlots(),
                LayoutCodec.decode(store.values.get(key)).getBottomSlots());
        assertEquals(v1, store.values.get(key + ".v1-backup"));
    }

    private static List<String> v1DefaultSlots() {
        return Arrays.asList(FeatureRegistry.BILLS_HOME, FeatureRegistry.INVENTORY_HOME,
                FeatureRegistry.RECIPES_HOME, FeatureRegistry.TODOS_HOME, FeatureRegistry.PROFILE_HOME);
    }

    private static FeatureLayout v1Layout(List<String> slots) {
        List<LayoutGroup> groups = new ArrayList<>();
        List<LayoutCard> cards = new ArrayList<>();
        int groupOrder = 0;
        for (FeatureRegistry.Group group : FeatureRegistry.groups()) {
            groups.add(new LayoutGroup(group.getId(), group.getTitle(), groupOrder++));
            int cardOrder = 0;
            for (FeatureDef feature : FeatureRegistry.all()) {
                if (!group.getId().equals(feature.getGroup())) continue;
                cards.add(new LayoutCard(feature.getFeatureId(), group.getId(), cardOrder++,
                        isV1Primary(feature.getFeatureId()) ? CardSize.M : CardSize.S, true));
            }
        }
        FeatureLayout layout = new FeatureLayout(1, groups, cards, slots);
        layout.setSchemaVersion(1);
        return layout;
    }

    private static boolean isV1Primary(String featureId) {
        return FeatureRegistry.BILLS_HOME.equals(featureId)
                || FeatureRegistry.INVENTORY_HOME.equals(featureId)
                || FeatureRegistry.RECIPES_HOME.equals(featureId)
                || FeatureRegistry.TODOS_HOME.equals(featureId)
                || FeatureRegistry.PROFILE_HOME.equals(featureId);
    }

    private static String v1Json(FeatureLayout layout) {
        return new Gson().toJson(layout);
    }

    private static LayoutCard card(FeatureLayout layout, String featureId) {
        for (LayoutCard card : layout.cardsInternal()) {
            if (featureId.equals(card.getFeatureId())) return card;
        }
        throw new IllegalArgumentException("card not found: " + featureId);
    }

    private static LayoutCard findCard(FeatureLayout layout, String featureId) {
        for (LayoutCard card : layout.getCards()) {
            if (featureId.equals(card.getFeatureId())) return card;
        }
        return null;
    }

    private static final class FakeStore implements LayoutStore {
        final Map<String, String> values = new HashMap<>();
        final Map<String, Integer> failures = new HashMap<>();
        boolean mutateOnFailure;

        @Override
        public String read(String key) {
            return values.get(key);
        }

        @Override
        public boolean write(String key, String value) {
            Integer remaining = failures.get(key);
            if (remaining != null && remaining > 0) {
                failures.put(key, remaining - 1);
                if (mutateOnFailure) values.put(key, value);
                return false;
            }
            values.put(key, value);
            return value.equals(values.get(key));
        }

        @Override
        public boolean remove(String key) {
            values.remove(key);
            return !values.containsKey(key);
        }
    }
}
