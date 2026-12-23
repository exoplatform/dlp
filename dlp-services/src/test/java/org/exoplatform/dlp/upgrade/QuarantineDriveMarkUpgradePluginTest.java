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
package org.exoplatform.dlp.upgrade;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Iterator;
import java.util.List;

import javax.jcr.ItemNotFoundException;
import javax.jcr.Node;
import javax.jcr.NodeIterator;
import javax.jcr.Property;
import javax.jcr.RepositoryException;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.commons.search.index.IndexingService;
import org.exoplatform.commons.upgrade.UpgradePluginExecutionContext;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.ValueParam;
import org.exoplatform.services.cms.documents.security.RecycleBinDriveMark;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ExtendedNode;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.common.SessionProvider;

public class QuarantineDriveMarkUpgradePluginTest {

  private static final String           TAKEN_FROM = "/Groups/spaces/team/Documents/report.txt";

  private MockedStatic<SessionProvider> sessionProviders;

  private RepositoryService             repositoryService;

  private ExtendedSession               session;

  private RecycleBinDriveMark           driveMark;

  private IndexingService               indexingService;

  private QuarantineDriveMarkUpgradePlugin plugin;

  @Before
  public void setUp() throws Exception {
    repositoryService = mock(RepositoryService.class);
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    SessionProvider systemProvider = mock(SessionProvider.class);
    sessionProviders = mockStatic(SessionProvider.class);
    sessionProviders.when(SessionProvider::createSystemProvider).thenReturn(systemProvider);
    session = mock(ExtendedSession.class);
    when(systemProvider.getSession("collaboration", repository)).thenReturn(session);
    driveMark = mock(RecycleBinDriveMark.class);
    indexingService = mock(IndexingService.class);
    plugin = new QuarantineDriveMarkUpgradePlugin(mock(SettingService.class), repositoryService, indexingService, params());
  }

  @After
  public void tearDown() {
    sessionProviders.close();
  }

  /**
   * A file of the quarantine that records no drive is marked with the drive
   * of its restore path, and saved, so its release takes the Recycle Bin's
   * test (481664), then left out of the index as the quarantine leaves it.
   * Mutants: the restore path not read (nothing marked); the file not taken
   * out of the index.
   */
  @Test
  public void aFileThatRecordsNoDriveIsMarkedFromItsRestorePath() throws Exception {
    Node file = file("report.txt", TAKEN_FROM, false);
    when(file.hasProperty("exo:recycleBinOwner")).thenReturn(false, true);
    quarantineHolds(file);

    assertEquals(1, plugin.markQuarantinedFiles(driveMark));

    verify(driveMark).mark(file, TAKEN_FROM);
    verify(session).save();
    verify(indexingService).unindex("file", "id-report.txt");
  }

  /**
   * A file whose drive is not resolved records none: it is not counted as
   * marked, and stays out of the index. Mutant: the file counted once the
   * mark returns.
   */
  @Test
  public void aFileWhoseDriveIsNotResolvedIsNotCounted() throws Exception {
    Node file = file("report.txt", TAKEN_FROM, false);
    quarantineHolds(file);

    assertEquals(0, plugin.markQuarantinedFiles(driveMark));

    verify(driveMark).mark(file, TAKEN_FROM);
    verify(indexingService).unindex("file", "id-report.txt");
  }

  /**
   * A file that already records a drive keeps it, and a node with no restore
   * path is no quarantined file. Mutant: the recorded drive not tested (the
   * file marked again).
   */
  @Test
  public void aFileThatRecordsADriveIsLeftAsItIs() throws Exception {
    Node marked = file("marked.txt", TAKEN_FROM, true);
    ExtendedNode pathless = mock(ExtendedNode.class);
    when(pathless.getIdentifier()).thenReturn("id-pathless");
    when(pathless.getPath()).thenReturn("/Quarantine/pathless");
    quarantineHolds(marked, pathless);

    assertEquals(0, plugin.markQuarantinedFiles(driveMark));

    verifyNoInteractions(driveMark, indexingService);
    verify(session, never()).save();
  }

  /**
   * A file whose drive cannot be recorded is left as it was, its pending
   * change discarded and the file out of the index, and the next one is still
   * marked; the run then throws, so that it is not recorded and is attempted
   * again at a later startup. Mutants: the failure ending the run (the next file left
   * unmarked); a file that failed not taken out of the index; the run
   * returning normally over the failure.
   */
  @Test
  public void aFileThatCannotBeMarkedDoesNotStopTheOthers() throws Exception {
    Node failing = file("failing.txt", TAKEN_FROM, false);
    Node next = file("next.txt", "/Groups/spaces/team/Documents/next.txt", false);
    when(next.hasProperty("exo:recycleBinOwner")).thenReturn(false, true);
    Node last = file("last.txt", "/Groups/spaces/team/Documents/last.txt", false);
    when(last.hasProperty("exo:recycleBinOwner")).thenReturn(false, true);
    doThrow(new RepositoryException("resolve")).when(driveMark).mark(failing, TAKEN_FROM);
    quarantineHolds(failing, next, last);

    IllegalStateException failure = assertThrows(IllegalStateException.class, () -> plugin.markQuarantinedFiles(driveMark));

    // the counts differ, so the message cannot swap them unseen
    assertTrue(failure.getMessage(), failure.getMessage().contains("2 file(s) marked, 1 could not be read or marked"));

    verify(session).refresh(false);
    verify(indexingService).unindex("file", "id-failing.txt");
    verify(driveMark).mark(next, "/Groups/spaces/team/Documents/next.txt");
  }

  /**
   * A file released between the listing and its turn is read again at its
   * turn, out of the quarantine, and left as it is: neither marked nor
   * unindexed. Mutant: the turn trusting the listing (the released file
   * marked).
   */
  @Test
  public void aFileReleasedSinceTheListingIsLeftAsItIs() throws Exception {
    Node file = file("report.txt", TAKEN_FROM, false);
    quarantineHolds(file);
    when(file.getPath()).thenReturn(TAKEN_FROM);

    assertEquals(0, plugin.markQuarantinedFiles(driveMark));

    verifyNoInteractions(driveMark, indexingService);
  }

  /**
   * A file gone since the listing, and one whose read fails, are left while
   * the run goes on: the next file is still marked. The run then throws for
   * the unreadable file only: a gone file is nothing to do. Mutants: the gone
   * file's read failure ending the run; a failure other than a repository one
   * ending it; the gone file counted as a failure.
   */
  @Test
  public void aFileGoneOrUnreadableAtItsTurnDoesNotStopTheOthers() throws Exception {
    Node gone = file("gone.txt", TAKEN_FROM, false);
    Node unreadable = file("unreadable.txt", TAKEN_FROM, false);
    Node next = file("next.txt", "/Groups/spaces/team/Documents/next.txt", false);
    when(next.hasProperty("exo:recycleBinOwner")).thenReturn(false, true);
    quarantineHolds(gone, unreadable, next);
    when(session.getNodeByIdentifier("id-gone.txt")).thenThrow(new ItemNotFoundException("gone"));
    when(session.getNodeByIdentifier("id-unreadable.txt")).thenThrow(new IllegalStateException("unreadable"));

    IllegalStateException failure = assertThrows(IllegalStateException.class, () -> plugin.markQuarantinedFiles(driveMark));

    assertTrue(failure.getMessage(), failure.getMessage().contains("1 file(s) marked, 1 could not be read or marked"));

    verify(driveMark).mark(next, "/Groups/spaces/team/Documents/next.txt");
    verify(indexingService, never()).unindex("file", "id-gone.txt");
    verify(indexingService, never()).unindex("file", "id-unreadable.txt");
  }

  /**
   * With no drive mark registered, the quarantine is not read. Mutant: the
   * missing mark not tested (the run fails on it).
   */
  @Test
  public void withNoDriveMarkNothingIsMarked() throws Exception {
    QuarantineDriveMarkUpgradePlugin noMark = new QuarantineDriveMarkUpgradePlugin(mock(SettingService.class),
                                                                                   repositoryService,
                                                                                   indexingService,
                                                                                   params()) {
      @Override
      void awaitServerStartup() {
        // started
      }

      @Override
      RecycleBinDriveMark getDriveMark() {
        return null;
      }
    };

    noMark.processUpgrade("1", "2");

    verify(session, never()).itemExists(any());
  }

  /**
   * A file whose own session cannot be opened at its turn is a failure, as
   * one that cannot be read: the run then throws, so that it is not recorded.
   * Mutant: that failure taken for a file with nothing to do.
   */
  @Test
  public void aFileWhoseSessionCannotBeOpenedFailsTheRun() throws Exception {
    ManageableRepository repository = repositoryService.getCurrentRepository();
    SessionProvider listing = mock(SessionProvider.class);
    when(listing.getSession("collaboration", repository)).thenReturn(session);
    SessionProvider failing = mock(SessionProvider.class);
    when(failing.getSession("collaboration", repository)).thenThrow(new RepositoryException("session"));
    sessionProviders.when(SessionProvider::createSystemProvider).thenReturn(listing, failing);
    quarantineHolds(file("closed.txt", TAKEN_FROM, false));

    IllegalStateException failure = assertThrows(IllegalStateException.class, () -> plugin.markQuarantinedFiles(driveMark));

    assertTrue(failure.getMessage(), failure.getMessage().contains("0 file(s) marked, 1 could not be read or marked"));
    verifyNoInteractions(driveMark);
  }

  /**
   * A run in which a file could not be marked fails the upgrade step itself,
   * so that the upgrade service records no execution; a run with nothing
   * failed returns. Mutant: the failure caught in processUpgrade.
   */
  @Test
  public void aRunWithAFailedFileIsNotRecorded() throws Exception {
    QuarantineDriveMarkUpgradePlugin started = new QuarantineDriveMarkUpgradePlugin(mock(SettingService.class),
                                                                                    repositoryService,
                                                                                    indexingService,
                                                                                    params()) {
      @Override
      void awaitServerStartup() {
        // started
      }

      @Override
      RecycleBinDriveMark getDriveMark() {
        return driveMark;
      }
    };
    Node failing = file("failing.txt", TAKEN_FROM, false);
    doThrow(new RepositoryException("resolve")).when(driveMark).mark(failing, TAKEN_FROM);
    quarantineHolds(failing);

    assertThrows(IllegalStateException.class, () -> started.processUpgrade("1", "2"));

    Node marked = file("marked.txt", TAKEN_FROM, true);
    quarantineHolds(marked);
    started.processUpgrade("1", "2");
  }

  /**
   * The base gate is kept: a run that threw during an upgrade to 7.3.1 left
   * 7.3.0 recorded with no execution, while the failed startup stored the
   * group's version, 7.3.1; the next startup at 7.3.1 still runs the step. A
   * first run that failed at the version the server already had waits for a
   * newer one. Mutants: the gate overridden to proceed or stop regardless; the
   * gate comparing with the group's version instead of the recorded one.
   */
  @Test
  public void aFailedRunIsAttemptedAgainUnderTheBaseGate() {
    assertTrue(plugin.shouldProceedToUpgrade("7.3.1", "7.3.0", null));
    assertTrue(plugin.shouldProceedToUpgrade("7.3.1", "7.3.1", new UpgradePluginExecutionContext("7.3.0", 0)));
    assertFalse(plugin.shouldProceedToUpgrade("7.3.0", "7.3.0", new UpgradePluginExecutionContext("7.3.0", 0)));
  }

  private void quarantineHolds(Node... files) throws RepositoryException {
    when(session.itemExists("/Quarantine")).thenReturn(true);
    Node quarantine = mock(Node.class);
    when(session.getItem("/Quarantine")).thenReturn(quarantine);
    Iterator<Node> iterator = List.of(files).iterator();
    NodeIterator nodes = mock(NodeIterator.class);
    when(nodes.hasNext()).thenAnswer(invocation -> iterator.hasNext());
    when(nodes.nextNode()).thenAnswer(invocation -> iterator.next());
    when(quarantine.getNodes()).thenReturn(nodes);
    for (Node file : files) {
      String id = ((ExtendedNode) file).getIdentifier();
      when(session.getNodeByIdentifier(id)).thenReturn(file);
    }
  }

  private Node file(String name, String restorePath, boolean recordsADrive) throws RepositoryException {
    ExtendedNode file = mock(ExtendedNode.class);
    when(file.getIdentifier()).thenReturn("id-" + name);
    when(file.getPath()).thenReturn("/Quarantine/" + name);
    when(file.hasProperty("exo:restorePath")).thenReturn(true);
    when(file.hasProperty("exo:recycleBinOwner")).thenReturn(recordsADrive);
    Property property = mock(Property.class);
    when(property.getString()).thenReturn(restorePath);
    when(file.getProperty("exo:restorePath")).thenReturn(property);
    return file;
  }

  private static InitParams params() {
    InitParams params = new InitParams();
    ValueParam group = new ValueParam();
    group.setName("product.group.id");
    group.setValue("org.exoplatform.social");
    params.addParameter(group);
    return params;
  }

}
