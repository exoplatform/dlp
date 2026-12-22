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
   * marked. Mutants: the failure ending the run (the next file left
   * unmarked); a file that failed not taken out of the index.
   */
  @Test
  public void aFileThatCannotBeMarkedDoesNotStopTheOthers() throws Exception {
    Node failing = file("failing.txt", TAKEN_FROM, false);
    Node next = file("next.txt", "/Groups/spaces/team/Documents/next.txt", false);
    when(next.hasProperty("exo:recycleBinOwner")).thenReturn(false, true);
    doThrow(new RepositoryException("resolve")).when(driveMark).mark(failing, TAKEN_FROM);
    quarantineHolds(failing, next);

    assertEquals(1, plugin.markQuarantinedFiles(driveMark));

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
   * the run goes on: the next file is still marked. Mutants: the gone file's
   * read failure ending the run; a failure other than a repository one ending
   * it.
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

    assertEquals(1, plugin.markQuarantinedFiles(driveMark));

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
