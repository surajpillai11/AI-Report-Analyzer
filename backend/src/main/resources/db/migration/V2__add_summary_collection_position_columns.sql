-- Adds the `position` column that Hibernate's @OrderColumn(name = "position")
-- requires on each @ElementCollection table backing DocumentSummary's
-- keyFindings / risks / recommendedActions lists.
--
-- Safe to run even if a table already has the column: each statement is
-- guarded so re-running this after a partial fix won't fail on a duplicate
-- column error.

-- document_summary_finding
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'document_summary_finding'
      AND column_name = 'position'
);
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE document_summary_finding ADD COLUMN position INT NOT NULL DEFAULT 0',
    'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- document_summary_risk
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'document_summary_risk'
      AND column_name = 'position'
);
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE document_summary_risk ADD COLUMN position INT NOT NULL DEFAULT 0',
    'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- document_summary_action
SET @col_exists = (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'document_summary_action'
      AND column_name = 'position'
);
SET @sql = IF(@col_exists = 0,
    'ALTER TABLE document_summary_action ADD COLUMN position INT NOT NULL DEFAULT 0',
    'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;