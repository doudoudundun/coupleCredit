package com.example.couplecredit.recipes;

import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.RecipeCookApiClient;
import com.example.couplecredit.api.RecipeCookModels;

import org.junit.Test;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class RecipeCookIntentStoreTest {
    private static final RecipeCookScope SCOPE = new RecipeCookScope(7, "https://fixture.invalid", 31);
    private static final RecipeCookModels.Result RECEIPT = new RecipeCookModels.Result(
            Collections.emptyList(), Collections.singletonList("fixture warning"),
            new RecipeCookModels.MealRecord(81, "炒饭", 420, "manual"));

    private static class Memory implements RecipeCookIntentStore.Persistence {
        String value;
        boolean failWrites;
        @Override public String read() { return value; }
        @Override public boolean write(String value) {
            if (failWrites) return false;
            this.value = value;
            return true;
        }
    }

    private static RecipeCookApiClient.Callback ignore() {
        return new RecipeCookApiClient.Callback() {
            @Override public void onSuccess(RecipeCookModels.Result result) { }
            @Override public void onError(ApiError error) { }
        };
    }

    private static ApiError ambiguous() {
        return ApiError.parse(409, "{\"error\":{\"code\":\"INGREDIENT_AMBIGUOUS\",\"message\":\"pick\","
                + "\"ambiguous\":[{\"ingredientId\":19,\"ingredientName\":\"鸡蛋\",\"quantity\":2,\"unit\":\"个\","
                + "\"candidates\":[{\"inventoryId\":91,\"name\":\"鸡蛋\",\"quantity\":6,\"unit\":\"个\"},"
                + "{\"inventoryId\":92,\"name\":\"鸡蛋\",\"quantity\":1,\"unit\":\"盒\"}]}]}}");
    }

    @Test public void prepareRestoresSameKeyWithoutTouchingOldCartStorage() {
        Memory memory = new Memory();
        RecipeCookIntentStore first = new RecipeCookIntentStore(memory);
        String key = first.prepare(SCOPE, 12).key;
        assertTrue(memory.value.contains(key));
        assertEquals(key, new RecipeCookIntentStore(memory).prepare(SCOPE, 12).key);
        assertEquals(1, first.list(SCOPE).size());
    }

    @Test public void independentOwnersCannotReadAnotherUsersServerOrRelationshipIntent() {
        RecipeCookIntentStore store = new RecipeCookIntentStore(new Memory());
        String key = store.prepare(SCOPE, 12).key;
        RecipeCookScope[] otherOwners = {
                new RecipeCookScope(8, SCOPE.baseUrl, 31),
                new RecipeCookScope(7, "https://second.fixture.invalid", 31),
                new RecipeCookScope(7, SCOPE.baseUrl, 0),
                new RecipeCookScope(7, SCOPE.baseUrl, 32)
        };
        for (RecipeCookScope owner : otherOwners) {
            assertNull(store.get(owner, 12));
            assertNotEquals(key, store.prepare(owner, 12).key);
        }
        assertEquals(key, store.get(new RecipeCookScope(7, SCOPE.baseUrl + "/", 31), 12).key);
    }

    @Test public void inFlightIntentIsDurableBeforeTransportAndCannotSubmitTwice() {
        Memory memory = new Memory();
        RecipeCookIntentStore store = new RecipeCookIntentStore(memory);
        AtomicInteger requests = new AtomicInteger();
        RecipeCookCoordinator.Transport transport = (scope, recipeId, key, choices, callback) -> {
            requests.incrementAndGet();
            assertTrue(memory.value.contains(key));
            assertEquals(RecipeCookIntentStore.State.SUBMITTING, store.get(scope, recipeId).state);
        };
        RecipeCookCoordinator.submit(store, SCOPE, 12, transport, ignore());
        RecipeCookCoordinator.submit(new RecipeCookIntentStore(memory), SCOPE, 12, transport, ignore());
        assertEquals(1, requests.get());
    }

    @Test public void lostProcessOrChangedLoginRecoversSubmittingAsUnknownUsingSameKey() {
        Memory memory = new Memory();
        RecipeCookIntentStore store = new RecipeCookIntentStore(memory, () -> "first-session");
        String key = store.prepare(SCOPE, 12).key;
        store.markSubmitting(SCOPE, key);
        RecipeCookIntentStore restored = new RecipeCookIntentStore(memory, () -> "next-session");
        assertEquals(RecipeCookIntentStore.State.UNKNOWN, restored.get(SCOPE, 12).state);
        assertEquals(key, restored.get(SCOPE, 12).key);
        assertEquals(key, restored.markSubmitting(SCOPE, key).key);
    }

    @Test public void unknownRequestRetriesSameKeyAndFreezesAllChosenIdsAcrossRestoration() {
        Memory memory = new Memory();
        RecipeCookIntentStore store = new RecipeCookIntentStore(memory);
        String firstKey = store.prepare(SCOPE, 12).key;
        store.markSubmitting(SCOPE, firstKey);
        store.markFailed(SCOPE, firstKey, ambiguous());
        RecipeCookIntentStore.Intent chosen = store.choose(SCOPE, firstKey, Collections.singletonMap("19", 92));
        assertNotEquals(firstKey, chosen.key);
        RecipeCookCoordinator.submit(store, SCOPE, 12, (scope, id, key, choices, callback) -> {
            assertEquals(chosen.key, key);
            assertEquals(Integer.valueOf(92), choices.get("19"));
            callback.onError(ApiError.transport("response lost"));
        }, ignore());
        RecipeCookIntentStore restored = new RecipeCookIntentStore(memory);
        assertEquals(RecipeCookIntentStore.State.UNKNOWN, restored.get(SCOPE, 12).state);
        assertThrows(IllegalStateException.class,
                () -> restored.choose(SCOPE, chosen.key, Collections.singletonMap("19", 91)));
        RecipeCookCoordinator.submit(restored, SCOPE, 12, (scope, id, key, choices, callback) -> {
            assertEquals(chosen.key, key);
            assertEquals(Integer.valueOf(92), choices.get("19"));
            callback.onSuccess(RECEIPT);
        }, ignore());
        assertEquals(RecipeCookIntentStore.State.SUCCEEDED, restored.get(SCOPE, 12).state);
    }

    @Test public void ambiguousChoiceIsExplicitCompleteAndCancelableBeforeAnyNewRequest() {
        RecipeCookIntentStore store = new RecipeCookIntentStore(new Memory());
        String key = store.prepare(SCOPE, 12).key;
        store.markSubmitting(SCOPE, key);
        store.markFailed(SCOPE, key, ambiguous());
        assertEquals(RecipeCookIntentStore.State.NEEDS_CHOICES, store.get(SCOPE, 12).state);
        assertEquals(2, store.get(SCOPE, 12).ambiguities.get(0).candidates.size());
        assertThrows(IllegalArgumentException.class, () -> store.choose(SCOPE, key, Collections.emptyMap()));
        assertThrows(IllegalArgumentException.class, () -> store.choose(SCOPE, key, Collections.singletonMap("19", 999)));
        assertThrows(IllegalStateException.class, () -> store.markSubmitting(SCOPE, key));
        assertEquals(RecipeCookIntentStore.State.CANCELLED, store.cancel(SCOPE, key).state);
    }

    @Test public void successfulDishIsNotExecutedAgainByBulkRetryOrRestoredPrepare() {
        Memory memory = new Memory();
        RecipeCookIntentStore store = new RecipeCookIntentStore(memory);
        AtomicInteger requests = new AtomicInteger();
        RecipeCookCoordinator.Transport transport = (scope, id, key, choices, callback) -> {
            requests.incrementAndGet();
            callback.onSuccess(RECEIPT);
        };
        RecipeCookCoordinator.submit(store, SCOPE, 12, transport, ignore());
        RecipeCookIntentStore restored = new RecipeCookIntentStore(memory);
        String completedKey = restored.get(SCOPE, 12).key;
        RecipeCookCoordinator.submit(restored, SCOPE, 12, transport, new RecipeCookApiClient.Callback() {
            @Override public void onSuccess(RecipeCookModels.Result result) { assertEquals(81, result.mealRecord.recordId); }
            @Override public void onError(ApiError error) { fail("completed receipt should be retained"); }
        });
        assertEquals(1, requests.get());
        assertEquals(completedKey, restored.prepare(SCOPE, 12).key);
        assertNotEquals(completedKey, restored.startNew(SCOPE, 12).key);
    }

    @Test public void firstDishSuccessAndSecondDishUnknownRemainIndependentAfterBatchRestore() {
        Memory memory = new Memory();
        RecipeCookIntentStore store = new RecipeCookIntentStore(memory);
        RecipeCookCoordinator.submit(store, SCOPE, 12, (scope, id, key, choices, callback) -> callback.onSuccess(RECEIPT), ignore());
        RecipeCookCoordinator.submit(store, SCOPE, 13, (scope, id, key, choices, callback) -> callback.onError(ApiError.transport("lost")), ignore());
        RecipeCookIntentStore restored = new RecipeCookIntentStore(memory);
        assertEquals(RecipeCookIntentStore.State.SUCCEEDED, restored.get(SCOPE, 12).state);
        assertEquals(RecipeCookIntentStore.State.UNKNOWN, restored.get(SCOPE, 13).state);
        assertEquals(2, restored.list(SCOPE).size());
    }

    @Test public void unknownOutcomesIncludeMalformedSuccessRateLimitAndBothIdempotencyErrors() {
        ApiError[] unknown = {
                ApiError.transport("timeout"), ApiError.plain(503, "down"), ApiError.plain(429, "rate limit"),
                ApiError.plain(200, "malformed receipt"),
                ApiError.parse(409, "{\"error\":{\"code\":\"IDEMPOTENCY_CONFLICT\"}}"),
                ApiError.parse(409, "{\"error\":{\"code\":\"IDEMPOTENCY_IN_PROGRESS\"}}")
        };
        for (ApiError error : unknown) {
            RecipeCookIntentStore store = new RecipeCookIntentStore(new Memory());
            String key = store.prepare(SCOPE, 12).key;
            store.markSubmitting(SCOPE, key);
            assertEquals(RecipeCookIntentStore.State.UNKNOWN, store.markFailed(SCOPE, key, error).state);
            assertEquals(key, store.get(SCOPE, 12).key);
            assertThrows(IllegalStateException.class, () -> store.cancel(SCOPE, key));
            assertThrows(IllegalStateException.class, () -> store.startNew(SCOPE, 12));
        }
    }

    @Test public void explicitClientRejectionIsFailedAndNeedsAnExplicitNewUserIntent() {
        RecipeCookIntentStore store = new RecipeCookIntentStore(new Memory());
        String key = store.prepare(SCOPE, 12).key;
        store.markSubmitting(SCOPE, key);
        RecipeCookIntentStore.Intent rejected = store.markFailed(SCOPE, key,
                ApiError.parse(404, "{\"error\":{\"code\":\"NOT_FOUND\",\"message\":\"recipe gone\"}}"));
        assertEquals(RecipeCookIntentStore.State.FAILED, rejected.state);
        assertEquals("NOT_FOUND", rejected.errorCode);
        assertEquals("recipe gone", rejected.errorMessage);
        assertEquals(key, store.prepare(SCOPE, 12).key);
        assertNotEquals(key, store.startNew(SCOPE, 12).key);
    }

    @Test public void unknownCanOnlyBeAbandonedAfterExplicitReviewAndNeverRollsBackAReceipt() {
        RecipeCookIntentStore store = new RecipeCookIntentStore(new Memory());
        String key = store.prepare(SCOPE, 12).key;
        store.markSubmitting(SCOPE, key);
        store.markFailed(SCOPE, key, ApiError.transport("lost"));
        assertEquals(RecipeCookIntentStore.State.CANCELLED, store.abandonAfterReview(SCOPE, key).state);
        assertEquals(key, store.prepare(SCOPE, 12).key);
        String nextKey = store.startNew(SCOPE, 12).key;
        assertThrows(IllegalStateException.class, () -> store.markSucceeded(SCOPE, key, RECEIPT));
        assertEquals(nextKey, store.get(SCOPE, 12).key);
    }

    @Test public void storageFailurePreventsAllRequestsAndDoesNotEraseOldIntent() {
        Memory memory = new Memory();
        RecipeCookIntentStore store = new RecipeCookIntentStore(memory);
        String key = store.prepare(SCOPE, 12).key;
        memory.failWrites = true;
        AtomicInteger requests = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        RecipeCookCoordinator.submit(store, SCOPE, 12, (scope, id, sentKey, choices, callback) -> requests.incrementAndGet(),
                new RecipeCookApiClient.Callback() {
                    @Override public void onSuccess(RecipeCookModels.Result result) { fail(); }
                    @Override public void onError(ApiError error) { errors.incrementAndGet(); }
                });
        assertEquals(0, requests.get());
        assertEquals(1, errors.get());
        assertEquals(key, store.get(SCOPE, 12).key);
        assertEquals(RecipeCookIntentStore.State.READY, store.get(SCOPE, 12).state);
    }

    @Test public void corruptedPersistenceFailsClosedRatherThanGeneratingFreshKey() {
        Memory memory = new Memory();
        memory.value = "{broken";
        RecipeCookIntentStore store = new RecipeCookIntentStore(memory);
        assertThrows(IllegalStateException.class, () -> store.prepare(SCOPE, 12));
        assertEquals("{broken", memory.value);
    }

    @Test public void resultPersistenceFailureKeepsOriginalKeyRecoverable() {
        Memory memory = new Memory();
        RecipeCookIntentStore store = new RecipeCookIntentStore(memory);
        String key = store.prepare(SCOPE, 12).key;
        RecipeCookCoordinator.submit(store, SCOPE, 12, (scope, id, sentKey, choices, callback) -> {
            memory.failWrites = true;
            callback.onSuccess(RECEIPT);
        }, ignore());
        assertEquals(key, store.get(SCOPE, 12).key);
        assertEquals(RecipeCookIntentStore.State.UNKNOWN, store.get(SCOPE, 12).state);
    }
}
