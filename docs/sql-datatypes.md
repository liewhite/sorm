| 用途 | MySQL | PostgreSQL | SQLite | H2 |
|------|-------|------------|--------|-----|
| 8字节整数 | BIGINT | BIGINT | INTEGER | BIGINT |
| 双精度浮点 | DOUBLE | DOUBLE PRECISION | REAL | DOUBLE PRECISION |
| 定长字符 | CHAR(n) | CHAR(n) | TEXT | CHAR(n) |
| 变长字符 | VARCHAR(n) | VARCHAR(n) | TEXT | VARCHAR(n) |
| 大文本 | LONGTEXT | TEXT | TEXT | CLOB |
| 定长二进制 | BINARY(n) | BYTEA | BLOB | BINARY(n) |
| 变长二进制 | VARBINARY(n) | BYTEA | BLOB | VARBINARY(n) |
| 大二进制 | LONGBLOB | BYTEA | BLOB | BLOB |
| 日期 | DATE | DATE | TEXT | DATE |
| 日期时间 | DATETIME | TIMESTAMP | TEXT | TIMESTAMP |
| 带时区时间 | TIMESTAMP | TIMESTAMPTZ | TEXT | TIMESTAMP WITH TIME ZONE |
| 布尔 | TINYINT(1) | BOOLEAN | INTEGER | BOOLEAN |

**注意事项：**
- SQLite 采用动态类型系统，只有 5 种存储类：NULL、INTEGER、REAL、TEXT、BLOB
- SQLite 日期时间通常存为 TEXT（ISO8601 格式）、INTEGER（Unix 时间戳）或 REAL（儒略日）
- SQLite 布尔值用 INTEGER 存储（0 = false，1 = true）