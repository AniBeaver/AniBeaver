-- AniBeaver beta (0.2.0), source 4ac0537908d02f154c6ddc12b7198beb58946cdf.
-- Desktop Room schema from the shipped Windows installer (EXE -> MSI -> Data.cab -> application JAR).
-- AniBeaver-0.2.0-installer.exe SHA-256: 9afc2d29940b24a4c447baf53751ec4e07cec428a31f248e0d17fc168e684085
-- javap -c on the generated AppDatabase_Impl RoomOpenDelegate: createAllTables and constructor version.
CREATE TABLE IF NOT EXISTS `AnimeEntryEntity` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `animeName` TEXT NOT NULL, `releaseYear` TEXT NOT NULL, `description` TEXT NOT NULL, `rating` REAL NOT NULL, `status` INTEGER NOT NULL, `releasingEvery` INTEGER NOT NULL, `coverArtSource` TEXT NOT NULL, `coverArtLocalPath` TEXT NOT NULL, `bannerArtSource` TEXT NOT NULL, `bannerArtLocalPath` TEXT NOT NULL, `customTagIds` TEXT NOT NULL, `studioTagIds` TEXT NOT NULL, `authorTagIds` TEXT NOT NULL, `genreTagIds` TEXT NOT NULL, `episodesTotal` INTEGER NOT NULL, `episodesProgress` INTEGER NOT NULL, `rewatches` INTEGER NOT NULL, `type` INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS `TagEntity` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `color` TEXT NOT NULL, `type` TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS `EntryTagEntity` (`entryId` INTEGER NOT NULL, `tagId` INTEGER NOT NULL, PRIMARY KEY(`entryId`, `tagId`), FOREIGN KEY(`entryId`) REFERENCES `AnimeEntryEntity`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`tagId`) REFERENCES `TagEntity`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE );
CREATE INDEX IF NOT EXISTS `index_EntryTagEntity_entryId` ON `EntryTagEntity` (`entryId`);
CREATE INDEX IF NOT EXISTS `index_EntryTagEntity_tagId` ON `EntryTagEntity` (`tagId`);
CREATE TABLE IF NOT EXISTS `ReferenceEntity` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `entryId` INTEGER NOT NULL, `note` TEXT NOT NULL, `anilistId` TEXT NOT NULL, `name` TEXT NOT NULL, `orderIndex` INTEGER NOT NULL, `isPriority` INTEGER NOT NULL, FOREIGN KEY(`entryId`) REFERENCES `AnimeEntryEntity`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE );
CREATE INDEX IF NOT EXISTS `index_ReferenceEntity_entryId` ON `ReferenceEntity` (`entryId`);
CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT);
INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '736a9eb7fb68e2cc490f03977fb48615');
PRAGMA user_version = 7;
