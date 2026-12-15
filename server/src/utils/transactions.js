async function withTransaction(pool, fn) {
  const conn = await pool.getConnection();
  try {
    await conn.beginTransaction();
    const result = await fn(conn);
    await conn.commit();
    return result;
  } catch (error) {
    try {
      await conn.rollback();
    } catch (rollbackError) {
      console.error("Transaction rollback failed:", rollbackError && rollbackError.message ? rollbackError.message : rollbackError);
    }
    throw error;
  } finally {
    conn.release();
  }
}

module.exports = { withTransaction };
