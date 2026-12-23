/*
 * Copyright (C) 2026 eXo Platform SAS
 *
 *  This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <gnu.org/licenses>.
 */
package org.exoplatform.dlp.constant;

/**
 * What the upgrade step that marks the files already in quarantine did with
 * one of them.
 */
public enum QuarantineMarkOutcome {

  /** The file now records the drive it was taken from. */
  MARKED,

  /**
   * Nothing to do: the file is gone before its turn, released, records no
   * restore path, is already marked, or its drive is not resolved.
   */
  LEFT,

  /**
   * The file, or the drive it was taken from, could not be read or written:
   * a file removed between its turn's read and the save of its mark included.
   */
  FAILED
}
