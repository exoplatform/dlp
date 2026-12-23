package org.exoplatform.dlp.connector;

import org.exoplatform.commons.search.index.IndexingService;
import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.container.ExoContainerContext;
import org.exoplatform.container.xml.InitParams;
import org.exoplatform.container.xml.PropertiesParam;
import org.exoplatform.dlp.dto.RestoredDlpItem;
import org.exoplatform.dlp.processor.DlpOperationProcessor;
import org.exoplatform.dlp.service.DlpPositiveItemService;
import org.exoplatform.dlp.service.RestoredDlpItemService;
import org.exoplatform.ecms.legacy.search.data.SearchResult;
import org.exoplatform.services.cms.documents.TrashService;
import org.exoplatform.services.cms.documents.security.RecycleBinDriveMark;
import org.exoplatform.services.cms.impl.Utils;
import org.exoplatform.services.cms.link.LinkManager;
import org.exoplatform.services.jcr.RepositoryService;
import org.exoplatform.services.jcr.core.ExtendedSession;
import org.exoplatform.services.jcr.core.ManageableRepository;
import org.exoplatform.services.jcr.ext.common.SessionProvider;
import org.exoplatform.services.wcm.core.NodetypeConstant;
import org.exoplatform.services.wcm.search.connector.FileSearchServiceConnector;
import org.exoplatform.services.wcm.utils.WCMCoreUtils;

import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.MockitoJUnitRunner;

import javax.jcr.*;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

@RunWith(MockitoJUnitRunner.class)
public class FileDlpConnectorTest {

  private static final String                            QUARANTINED_FROM      = "/Groups/spaces/space/Documents/fileName";

  private static final MockedStatic<ExoContainerContext> EXO_CONTAINER_CONTEXT = mockStatic(ExoContainerContext.class);

  private static final MockedStatic<CommonsUtils>        COMMONS_UTILS         = mockStatic(CommonsUtils.class);

  private static final MockedStatic<WCMCoreUtils>        WCM_CORE_UTILS        = mockStatic(WCMCoreUtils.class);

  private static final MockedStatic<Utils>               UTILS                 = mockStatic(Utils.class);

  @Mock
  private RepositoryService          repositoryService;

  @Mock
  private IndexingService            indexingService;

  @Mock
  private FileSearchServiceConnector fileSearchServiceConnector;

  @Mock
  private RestoredDlpItemService     restoredDlpItemService;

  @Mock
  private DlpOperationProcessor      dlpOperationProcessor;

  @Mock
  private TrashService               trashService;

  @Mock
  private LinkManager                linkManager;

  private FileDlpConnector           fileDlpConnector;

  @AfterClass
  public static void afterRunBare() throws Exception { // NOSONAR
    EXO_CONTAINER_CONTEXT.close();
    COMMONS_UTILS.close();
    WCM_CORE_UTILS.close();
    UTILS.close();
  }

  @Before
  public void setUp() throws Exception {
    InitParams params = new InitParams();
    PropertiesParam constructorParams = new PropertiesParam();
    constructorParams.setName("constructor.params");
    constructorParams.setProperty("type", "file");
    constructorParams.setProperty("enabled", "true");
    constructorParams.setProperty("displayName", "file");
    params.addParameter(constructorParams);
    fileDlpConnector = new FileDlpConnector(params,
                                            fileSearchServiceConnector,
                                            repositoryService,
                                            indexingService,
                                            dlpOperationProcessor,
                                            restoredDlpItemService,
                                            linkManager,
                                            trashService);
  }

  @Test
  public void processItem() throws Exception {
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    ExtendedSession session = mock(ExtendedSession.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);

    Node item = mock(Node.class);
    when(session.getNodeByIdentifier("1")).thenReturn(item);
    when(fileSearchServiceConnector.isIndexed(any(), anyString())).thenReturn(true);
    when(trashService.isInTrash(any())).thenReturn(true);
    assertTrue(fileDlpConnector.processItem("1"));

    when(trashService.isInTrash(any())).thenReturn(false);
    when(dlpOperationProcessor.getKeywords()).thenReturn("test");
    SearchResult searchResult = new SearchResult("url", "title", "test", "detail", "imageUri", 1321332, 1L);
    searchResult.setExcerpts(Map.of("title", List.of("test")));
    when(fileSearchServiceConnector.searchByEntityId(any(), anyString(), anyString())).thenReturn(List.of(searchResult));
    when(session.getWorkspace()).thenReturn(mock(Workspace.class));
    when(item.getName()).thenReturn("fileName");
    when(item.getPath()).thenReturn("path/Quarantine");
    when(item.getUUID()).thenReturn("123");
    when(restoredDlpItemService.getRestoredDlpItemByReference(item.getUUID())).thenReturn(new RestoredDlpItem());
    boolean process = fileDlpConnector.processItem("1");
    verify(fileSearchServiceConnector, times(1)).searchByEntityId(any(), anyString(), anyString());
    assertTrue(process);

    doThrow(new RepositoryException()).when(session).getNodeByIdentifier("1");
    assertTrue(fileDlpConnector.processItem("1"));
  }

  @Test
  public void processItemInQuarantine() throws Exception {
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    ExtendedSession session = mock(ExtendedSession.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    Node item = mock(Node.class);
    when(session.getNodeByIdentifier("1")).thenReturn(item);
    when(item.getPath()).thenReturn("/Quarantine/fileName");

    assertTrue(fileDlpConnector.processItem("1"));
    verify(fileSearchServiceConnector, never()).isIndexed(any(), anyString());
  }

  @Test
  public void restorePositiveItem() throws Exception {
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    ExtendedSession session = mock(ExtendedSession.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);

    Node item = mock(Node.class);
    Property property = mock(Property.class);
    Workspace workspace = mock(Workspace.class);
    Node parent = mock(Node.class);
    NodeIterator nodeIterator = mock(NodeIterator.class);

    when(session.getNodeByIdentifier("1")).thenReturn(item);
    when(item.getName()).thenReturn("fileName");
    Node link = mock(Node.class);
    when(link.isNodeType("exo:exoDlpItem")).thenReturn(true);
    Node clearedLink = mock(Node.class);
    Node failingLink = mock(Node.class);
    when(failingLink.isNodeType("exo:exoDlpItem")).thenReturn(true);
    doThrow(new RepositoryException("link")).when(failingLink).removeMixin("exo:exoDlpItem");
    when(linkManager.getAllLinks(item, NodetypeConstant.EXO_SYMLINK, sessionProvider)).thenReturn(List.of(failingLink, link, clearedLink));
    when(session.getItem("/Quarantine")).thenReturn(item);
    when(item.getSession()).thenReturn(session);
    when(item.getProperty("exo:restorePath")).thenReturn(property);
    when(property.getString()).thenReturn("restorePath");
    when(item.getPath()).thenReturn("/Quarantine/fileName");
    when(session.getItem("/Quarantine/fileName")).thenReturn(item);
    when(session.getWorkspace()).thenReturn(workspace);
    when(session.getItem("restorePath")).thenReturn(item);

    when(item.getParent()).thenReturn(parent);
    when(parent.getNodes(item.getName())).thenReturn(nodeIterator);
    assertTrue(fileDlpConnector.restorePositiveItem("1"));

    verify(workspace, times(1)).move("/Quarantine/fileName", "restorePath");
    // A link that cannot be cleared leaves the links after it cleared.
    verify(link, times(1)).removeMixin("exo:exoDlpItem");
    verify(link, times(1)).save();
    // A link that no longer has the mark is left: removing it again throws (481664).
    verify(clearedLink, never()).removeMixin("exo:exoDlpItem");
    // A link that cannot be cleared does not undo the release, which is done.
    verify(indexingService, times(1)).reindex("file", "1");
    // A released file is not taken out of the index. Mutant: the unindex on
    // every release.
    verify(indexingService, never()).unindex("file", "1");
    verify(restoredDlpItemService, times(1)).addRestoredDlpItem(any());
  }

  /**
   * A release whose move fails says so, so that its item is kept for another
   * release, its links keeping their mark for it (481664), and the file stays
   * out of the index. Mutants: the release reported as done before its move;
   * the links cleared before it; no unindex on a failed release.
   */
  @Test
  public void aReleaseWhoseMoveFailsReportsIt() throws Exception {
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    ExtendedSession session = mock(ExtendedSession.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    Node item = mock(Node.class);
    Property property = mock(Property.class);
    Workspace workspace = mock(Workspace.class);
    when(session.getNodeByIdentifier("1")).thenReturn(item);
    when(item.getName()).thenReturn("fileName");
    when(session.getItem("/Quarantine")).thenReturn(item);
    when(item.getSession()).thenReturn(session);
    when(item.getProperty("exo:restorePath")).thenReturn(property);
    when(property.getString()).thenReturn("restorePath");
    when(item.getPath()).thenReturn("/Quarantine/fileName");
    when(session.getItem("/Quarantine/fileName")).thenReturn(item);
    when(session.getWorkspace()).thenReturn(workspace);
    doThrow(new RepositoryException("move")).when(workspace).move("/Quarantine/fileName", "restorePath");
    Node link = mock(Node.class);
    // Read only by a release that clears the links before its move.
    lenient().when(link.isNodeType("exo:exoDlpItem")).thenReturn(true);
    lenient().when(linkManager.getAllLinks(item, NodetypeConstant.EXO_SYMLINK, sessionProvider)).thenReturn(List.of(link));

    assertFalse(fileDlpConnector.restorePositiveItem("1"));
    verify(indexingService, never()).reindex("file", "1");
    verify(indexingService).unindex("file", "1");
    // Its links keep their mark for the next release.
    verify(link, never()).removeMixin("exo:exoDlpItem");
  }

  /**
   * A failed release whose file cannot be read again keeps it out of the index,
   * since it may still be quarantined, whether the read fails on the
   * repository or otherwise. Mutants: that read's failure taken as a file out
   * of the quarantine; a failure other than a repository one not caught.
   */
  @Test
  public void aFailedReleaseWhoseFileCannotBeReadAgainUnindexesIt() throws Exception {
    failedReleaseWhoseSecondReadThrows(new RepositoryException("read"));
  }

  @Test
  public void aFailedReleaseWhoseFileReadAgainFailsOtherwiseUnindexesIt() throws Exception {
    failedReleaseWhoseSecondReadThrows(new IllegalStateException("read"));
  }

  private void failedReleaseWhoseSecondReadThrows(Exception readFailure) throws Exception {
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    ExtendedSession session = mock(ExtendedSession.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    Node item = mock(Node.class);
    Property property = mock(Property.class);
    Workspace workspace = mock(Workspace.class);
    when(session.getNodeByIdentifier("1")).thenReturn(item).thenThrow(readFailure);
    when(item.getName()).thenReturn("fileName");
    when(session.getItem("/Quarantine")).thenReturn(item);
    when(item.getSession()).thenReturn(session);
    when(item.getProperty("exo:restorePath")).thenReturn(property);
    when(property.getString()).thenReturn("restorePath");
    when(item.getPath()).thenReturn("/Quarantine/fileName");
    when(session.getItem("/Quarantine/fileName")).thenReturn(item);
    when(session.getWorkspace()).thenReturn(workspace);
    doThrow(new RepositoryException("move")).when(workspace).move("/Quarantine/fileName", "restorePath");

    assertFalse(fileDlpConnector.restorePositiveItem("1"));
    verify(indexingService).unindex("file", "1");
  }

  /**
   * A release that another release overtakes, once this one has read the file
   * in quarantine, no longer finds the file at its quarantine path and fails
   * before its move, and leaves the index of the file the other release
   * brought back as it is. Mutant: the unindex on every failed release (the
   * released file dropped from the index).
   */
  @Test
  public void aReleaseOvertakenByAnotherLeavesTheReleasedFileIndex() throws Exception {
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    ExtendedSession session = mock(ExtendedSession.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    Node item = mock(Node.class);
    when(session.getNodeByIdentifier("1")).thenReturn(item);
    when(item.getName()).thenReturn("fileName");
    // in quarantine at the release's test and its read, back in its drive when
    // the release reads it again after failing
    when(item.getPath()).thenReturn("/Quarantine/fileName",
                                    "/Quarantine/fileName",
                                    "/Groups/spaces/team/Documents/fileName");
    Node quarantine = mock(Node.class);
    when(quarantine.getSession()).thenReturn(session);
    when(session.getItem("/Quarantine")).thenReturn(quarantine);
    when(session.getItem("/Quarantine/fileName")).thenThrow(new PathNotFoundException("/Quarantine/fileName"));

    assertFalse(fileDlpConnector.restorePositiveItem("1"));
    verify(indexingService, never()).unindex("file", "1");
    verify(indexingService, never()).reindex("file", "1");
  }

  /**
   * The item of a file that is no longer in quarantine, which outlived the
   * release that brought the file back (its delete failed, or the server
   * stopped in between), is not released again: a file put in the trash since
   * holds the trash's restore path, which a release would read and move the
   * file to, out of the trash. The release is refused before that read, so the
   * item is kept; a folder whose name only begins like the quarantine's is
   * outside it. Mutants: the quarantine test removed (the trashed file moved
   * out of the trash); its trailing slash dropped (the look-alike released).
   */
  @Test
  public void aReleaseOfAFileOutsideTheQuarantineMovesNothing() throws Exception {
    RecycleBinDriveMark driveMark = mock(RecycleBinDriveMark.class);
    EXO_CONTAINER_CONTEXT.when(() -> ExoContainerContext.getService(RecycleBinDriveMark.class)).thenReturn(driveMark);
    try {
      ManageableRepository repository = mock(ManageableRepository.class);
      when(repositoryService.getCurrentRepository()).thenReturn(repository);
      ExtendedSession session = mock(ExtendedSession.class);
      SessionProvider sessionProvider = mock(SessionProvider.class);
      WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
      when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
      Node quarantine = mock(Node.class);
      // Read only by a release that goes past the quarantine test.
      lenient().when(quarantine.getSession()).thenReturn(session);
      lenient().when(session.getItem("/Quarantine")).thenReturn(quarantine);
      Property trashRestorePath = mock(Property.class);
      lenient().when(trashRestorePath.getString()).thenReturn("/Groups/spaces/team/Documents/fileName");

      Node trashed = mock(Node.class);
      when(session.getNodeByIdentifier("1")).thenReturn(trashed);
      when(trashed.getName()).thenReturn("fileName");
      when(trashed.getPath()).thenReturn("/Trash/fileName");
      lenient().when(session.getItem("/Trash/fileName")).thenReturn(trashed);
      lenient().when(trashed.getProperty("exo:restorePath")).thenReturn(trashRestorePath);

      Node lookalike = mock(Node.class);
      when(session.getNodeByIdentifier("2")).thenReturn(lookalike);
      when(lookalike.getName()).thenReturn("fileName");
      when(lookalike.getPath()).thenReturn("/QuarantineArchive/fileName");
      lenient().when(session.getItem("/QuarantineArchive/fileName")).thenReturn(lookalike);
      lenient().when(lookalike.getProperty("exo:restorePath")).thenReturn(trashRestorePath);

      assertFalse(fileDlpConnector.restorePositiveItem("1"));
      assertFalse(fileDlpConnector.restorePositiveItem("2"));

      verify(trashed, never()).getProperty("exo:restorePath");
      verify(lookalike, never()).getProperty("exo:restorePath");
      verify(driveMark, never()).moveBack(any(), anyString(), anyString());
      verify(session, never()).getWorkspace();
      verify(indexingService, never()).unindex(anyString(), anyString());
      verify(indexingService, never()).reindex(anyString(), anyString());
      verify(restoredDlpItemService, never()).addRestoredDlpItem(any());
      verify(session, times(2)).logout();
    } finally {
      EXO_CONTAINER_CONTEXT.reset();
    }
  }

  /**
   * A release that cannot read the quarantine moves nothing and says so, so
   * that its item is kept, and runs nothing a release runs: its links keep
   * their mark, the file is not indexed or recorded as restored (481664).
   * Mutants: that early return reported as a release (the item deleted, the
   * file left in the quarantine); the success path run anyway.
   */
  @Test
  public void aReleaseThatCannotReadTheQuarantineReportsIt() throws Exception {
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    ExtendedSession session = mock(ExtendedSession.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    Node item = mock(Node.class);
    when(session.getNodeByIdentifier("1")).thenReturn(item);
    when(item.getName()).thenReturn("fileName");
    when(item.getPath()).thenReturn("/Quarantine/fileName");
    when(session.getItem("/Quarantine")).thenThrow(new PathNotFoundException("/Quarantine"));
    Node link = mock(Node.class);
    // Read only by a release that clears the links before its move.
    lenient().when(link.isNodeType("exo:exoDlpItem")).thenReturn(true);
    lenient().when(linkManager.getAllLinks(item, NodetypeConstant.EXO_SYMLINK, sessionProvider)).thenReturn(List.of(link));

    assertFalse(fileDlpConnector.restorePositiveItem("1"));
    verify(session, never()).getWorkspace();
    verify(link, never()).removeMixin("exo:exoDlpItem");
    verify(indexingService, never()).reindex("file", "1");
    verify(restoredDlpItemService, never()).addRestoredDlpItem(any());
  }

  /**
   * A release whose move is saved stays a release when its quarantine marks
   * cannot be cleared after it: the file is back, so its item goes (481664).
   * Mutant: a failure after the move reported as a failed release (the item
   * kept for a file no longer in the quarantine).
   */
  @Test
  public void aReleaseWhoseMarksCannotBeClearedIsStillAReleaseThatHappened() throws Exception {
    RecycleBinDriveMark driveMark = mock(RecycleBinDriveMark.class);
    EXO_CONTAINER_CONTEXT.when(() -> ExoContainerContext.getService(RecycleBinDriveMark.class)).thenReturn(driveMark);
    try {
      ManageableRepository repository = mock(ManageableRepository.class);
      when(repositoryService.getCurrentRepository()).thenReturn(repository);
      ExtendedSession session = mock(ExtendedSession.class);
      SessionProvider sessionProvider = mock(SessionProvider.class);
      WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
      when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
      Node item = mock(Node.class);
      Property property = mock(Property.class);
      when(session.getNodeByIdentifier("1")).thenReturn(item);
      when(item.getName()).thenReturn("fileName");
      when(item.getUUID()).thenReturn("123");
      when(session.getItem("/Quarantine")).thenReturn(item);
      when(item.getSession()).thenReturn(session);
      when(item.getProperty("exo:restorePath")).thenReturn(property);
      when(property.getString()).thenReturn("restorePath");
      when(item.getPath()).thenReturn("/Quarantine/fileName");
      when(session.getItem("/Quarantine/fileName")).thenReturn(item);
      when(session.getNodeByUUID("123")).thenThrow(new RepositoryException("unmark"));

      assertTrue(fileDlpConnector.restorePositiveItem("1"));

      verify(driveMark).moveBack(session, "/Quarantine/fileName", "restorePath");
      verify(session).refresh(false);
      verify(indexingService).reindex("file", "1");
    } finally {
      EXO_CONTAINER_CONTEXT.reset();
    }
  }

  /**
   * A released file goes back through the Recycle Bin's drive mark when one is
   * registered, which tells the move listener whether it is back in the drive
   * it was taken from, and loses the mark the quarantine gave it once it is
   * back, the mark being what that test reads; with none, the plain move of
   * {@link #restorePositiveItem()}. Mutant: the mark taken off before the
   * move (the file arrives).
   */
  @Test
  public void aReleasedFileGoesBackThroughTheDriveMarkAndLosesTheMark() throws Exception {
    RecycleBinDriveMark driveMark = mock(RecycleBinDriveMark.class);
    EXO_CONTAINER_CONTEXT.when(() -> ExoContainerContext.getService(RecycleBinDriveMark.class)).thenReturn(driveMark);
    try {
      ManageableRepository repository = mock(ManageableRepository.class);
      when(repositoryService.getCurrentRepository()).thenReturn(repository);
      ExtendedSession session = mock(ExtendedSession.class);
      SessionProvider sessionProvider = mock(SessionProvider.class);
      WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
      when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
      Node item = mock(Node.class);
      Property property = mock(Property.class);
      Node parent = mock(Node.class);
      Node released = mock(Node.class);
      when(session.getNodeByIdentifier("1")).thenReturn(item);
      when(item.getName()).thenReturn("fileName");
      when(item.getUUID()).thenReturn("123");
      when(session.getItem("/Quarantine")).thenReturn(item);
      when(item.getSession()).thenReturn(session);
      when(item.getProperty("exo:restorePath")).thenReturn(property);
      when(property.getString()).thenReturn("restorePath");
      when(item.getPath()).thenReturn("/Quarantine/fileName");
      when(session.getItem("/Quarantine/fileName")).thenReturn(item);
      when(session.getItem("restorePath")).thenReturn(item);
      when(session.getNodeByUUID("123")).thenReturn(released);
      when(item.getParent()).thenReturn(parent);
      when(parent.getNodes("fileName")).thenReturn(mock(NodeIterator.class));

      fileDlpConnector.restorePositiveItem("1");

      InOrder inOrder = inOrder(driveMark);
      inOrder.verify(driveMark).moveBack(session, "/Quarantine/fileName", "restorePath");
      inOrder.verify(driveMark).unmark(released);
      verify(session, never()).getWorkspace();
      verify(indexingService).reindex("file", "1");
    } finally {
      EXO_CONTAINER_CONTEXT.reset();
    }
  }

  /**
   * A file put in quarantine records the drive it was taken from, as the
   * Recycle Bin's deletion does, once where it goes back is saved: the
   * release's test reads it.
   */
  @Test
  public void aQuarantinedFileRecordsTheDriveItWasTakenFrom() throws Exception {
    RecycleBinDriveMark driveMark = mock(RecycleBinDriveMark.class);
    EXO_CONTAINER_CONTEXT.when(() -> ExoContainerContext.getService(RecycleBinDriveMark.class)).thenReturn(driveMark);
    try {
      Node quarantined = quarantineAFile();

      InOrder inOrder = inOrder(quarantined, driveMark);
      inOrder.verify(quarantined).setProperty("exo:restorePath", QUARANTINED_FROM);
      inOrder.verify(quarantined).save();
      inOrder.verify(driveMark).mark(quarantined, QUARANTINED_FROM);
      inOrder.verify(quarantined).save();
    } finally {
      EXO_CONTAINER_CONTEXT.reset();
    }
  }

  /**
   * A drive the quarantine cannot record leaves the file with the path it
   * goes back to, saved before: it is released as a file that records no
   * drive. Mutant: the drive recorded in the save of the restore path (the
   * path is lost with it).
   */
  @Test
  public void aDriveThatCannotBeRecordedLeavesTheFileItsRestorePath() throws Exception {
    RecycleBinDriveMark driveMark = mock(RecycleBinDriveMark.class);
    EXO_CONTAINER_CONTEXT.when(() -> ExoContainerContext.getService(RecycleBinDriveMark.class)).thenReturn(driveMark);
    doThrow(new RepositoryException("no drive")).when(driveMark).mark(any(Node.class), eq(QUARANTINED_FROM));
    try {
      Node quarantined = quarantineAFile();

      InOrder inOrder = inOrder(quarantined, driveMark);
      inOrder.verify(quarantined).setProperty("exo:restorePath", QUARANTINED_FROM);
      inOrder.verify(quarantined).save();
      inOrder.verify(driveMark).mark(quarantined, QUARANTINED_FROM);
      inOrder.verify(quarantined).refresh(false);
      verify(quarantined, times(1)).save();
    } finally {
      EXO_CONTAINER_CONTEXT.reset();
    }
  }

  @Test
  public void treatItem() throws Exception {
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    ExtendedSession session = mock(ExtendedSession.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    Node item = mock(Node.class);
    Workspace workspace = mock(Workspace.class);

    when(session.getWorkspace()).thenReturn(workspace);
    when(session.getNodeByIdentifier("1")).thenReturn(item);
    when(item.getName()).thenReturn("fileName");
    when(item.getPath()).thenReturn("/Quarantine/path");
    when(item.getUUID()).thenReturn("123");
    when(restoredDlpItemService.getRestoredDlpItemByReference(item.getUUID())).thenReturn(new RestoredDlpItem());
    SearchResult searchResult = new SearchResult("url", "title", "test", "detail", "imageUri", 1321332, 1L);
    searchResult.setExcerpts(Map.of("title", List.of("test")));
    fileDlpConnector.treatItem("1", List.of(searchResult));

    verify(workspace, times(0)).move(item.getPath(), "/Quarantine/fileName");

    when(restoredDlpItemService.getRestoredDlpItemByReference(item.getUUID())).thenReturn(null);
    Node link = mock(Node.class);
    // A link that cannot be marked does not keep the file, then in
    // quarantine, from being unindexed and given its DLP item, nor the links
    // after it from being marked.
    Node failingLink = mock(Node.class);
    doThrow(new RepositoryException("link")).when(failingLink).addMixin("exo:exoDlpItem");
    when(linkManager.getAllLinks(item, NodetypeConstant.EXO_SYMLINK, sessionProvider)).thenReturn(List.of(failingLink, link));
    when(item.getPath()).thenReturn("/path");
    COMMONS_UTILS.when(() -> CommonsUtils.getService(DlpPositiveItemService.class)).thenReturn(mock(DlpPositiveItemService.class));
    Property titleProperty = mock(Property.class);
    Property lastModifierProperty = mock(Property.class);

    when(titleProperty.getString()).thenReturn("title");
    when(item.getProperty(NodetypeConstant.EXO_TITLE)).thenReturn(titleProperty);
    when(item.hasProperty(NodetypeConstant.EXO_TITLE)).thenReturn(true);

    when(lastModifierProperty.getString()).thenReturn("user");
    when(item.hasProperty(NodetypeConstant.EXO_LAST_MODIFIER)).thenReturn(true);
    when(item.getProperty(NodetypeConstant.EXO_LAST_MODIFIER)).thenReturn(lastModifierProperty);
    when(dlpOperationProcessor.getKeywords()).thenReturn("test");
    when(session.getItem("/Quarantine")).thenReturn(item);
    NodeIterator nodeIterator = mock(NodeIterator.class);
    when(item.getNodes("fileName")).thenReturn(nodeIterator);
    Node quarantined = mock(Node.class);
    when(nodeIterator.hasNext()).thenReturn(true, false);
    when(nodeIterator.nextNode()).thenReturn(quarantined);

    fileDlpConnector.treatItem("1", List.of(searchResult));
    verify(indexingService, times(1)).unindex("file", "1");
    verify(workspace, times(1)).move(item.getPath(), "/Quarantine/fileName");
    verify(link).addMixin("exo:exoDlpItem");
    verify(link).save();
    // The file leaves the index once its restore path is written. Mutant: the
    // unindex queued before the quarantine's writes.
    InOrder written = inOrder(quarantined, indexingService);
    written.verify(quarantined).save();
    written.verify(indexingService).unindex("file", "1");
  }

  /**
   * A file whose move into the quarantine fails leaves its links as they
   * were: a marked link is hidden from ecms' document listings, and with no
   * DLP item saved nothing would ever clear it. Mutant: the links marked before
   * the move.
   */
  @Test
  public void aQuarantineWhoseMoveFailsLeavesTheLinksUnmarked() throws Exception {
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    ExtendedSession session = mock(ExtendedSession.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    Node item = mock(Node.class);
    Workspace workspace = mock(Workspace.class);
    when(session.getWorkspace()).thenReturn(workspace);
    when(session.getNodeByIdentifier("1")).thenReturn(item);
    when(item.getName()).thenReturn("fileName");
    when(item.getPath()).thenReturn("/path");
    when(item.getUUID()).thenReturn("123");
    Node link = mock(Node.class);
    // Read only by a quarantine that marks the links before its move.
    lenient().when(linkManager.getAllLinks(item, NodetypeConstant.EXO_SYMLINK, sessionProvider)).thenReturn(List.of(link));
    doThrow(new RepositoryException("move")).when(workspace).move("/path", "/Quarantine/fileName");
    SearchResult searchResult = new SearchResult("url", "title", "test", "detail", "imageUri", 1321332, 1L);
    searchResult.setExcerpts(Map.of("title", List.of("test")));

    fileDlpConnector.treatItem("1", List.of(searchResult));

    verify(link, never()).addMixin("exo:exoDlpItem");
    verify(indexingService, never()).unindex("file", "1");
  }

  /**
   * A quarantine whose DLP item cannot be saved still leaves the file out of
   * the index. Mutant: the unindex queued only once the item and the restore
   * path are written.
   */
  @Test
  public void aQuarantineWhoseItemCannotBeSavedStillUnindexesTheFile() throws Exception {
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    ExtendedSession session = mock(ExtendedSession.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    Node item = mock(Node.class);
    Workspace workspace = mock(Workspace.class);
    when(session.getWorkspace()).thenReturn(workspace);
    when(session.getNodeByIdentifier("1")).thenReturn(item);
    when(item.getName()).thenReturn("fileName");
    when(item.getPath()).thenReturn("/path");
    when(item.getUUID()).thenReturn("123");
    DlpPositiveItemService dlpPositiveItemService = mock(DlpPositiveItemService.class);
    COMMONS_UTILS.when(() -> CommonsUtils.getService(DlpPositiveItemService.class)).thenReturn(dlpPositiveItemService);
    doThrow(new IllegalStateException("item")).when(dlpPositiveItemService).addDlpPositiveItem(any());
    when(dlpOperationProcessor.getKeywords()).thenReturn("test");
    SearchResult searchResult = new SearchResult("url", "title", "test", "detail", "imageUri", 1321332, 1L);
    searchResult.setExcerpts(Map.of("title", List.of("test")));

    fileDlpConnector.treatItem("1", List.of(searchResult));

    verify(workspace).move("/path", "/Quarantine/fileName");
    verify(indexingService).unindex("file", "1");
  }

  @Test
  public void removePositiveItem() throws Exception {
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    ExtendedSession session = mock(ExtendedSession.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    Node item = mock(Node.class);
    Node dlpQuarantineNode = mock(Node.class);

    when(session.getNodeByIdentifier("1")).thenReturn(item);
    when(item.getPath()).thenReturn("/Quarantine/file");
    when(session.getItem("/Quarantine")).thenReturn(dlpQuarantineNode);

    fileDlpConnector.removePositiveItem("1");

    UTILS.verify(() -> times(1));
    Utils.removeDeadSymlinks(item, false);
    verify(item, times(1)).remove();
    verify(dlpQuarantineNode, times(1)).save();
  }

  /**
   * The item of a file a release already brought back to its drive, which
   * outlived the release (its delete failed, or the server stopped in
   * between), is deleted without its file: the file is left in its drive,
   * with its links. Mutant: the quarantine path test removed.
   */
  @Test
  public void removePositiveItemLeavesAFileOutsideTheQuarantine() throws Exception {
    // the static mock records the other tests' calls
    UTILS.clearInvocations();
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    ExtendedSession session = mock(ExtendedSession.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    Node released = mock(Node.class);
    Node dlpQuarantineNode = mock(Node.class);
    when(session.getNodeByIdentifier("2")).thenReturn(released);
    when(released.getPath()).thenReturn("/Groups/spaces/space/Documents/file");
    when(session.getItem("/Quarantine")).thenReturn(dlpQuarantineNode);
    // a file whose name only begins like the quarantine folder is outside it
    Node lookalike = mock(Node.class);
    when(session.getNodeByIdentifier("3")).thenReturn(lookalike);
    when(lookalike.getPath()).thenReturn("/QuarantineArchive/file");

    fileDlpConnector.removePositiveItem("2");
    fileDlpConnector.removePositiveItem("3");

    verify(released, never()).remove();
    verify(lookalike, never()).remove();
    verify(dlpQuarantineNode, never()).save();
    UTILS.verify(() -> Utils.removeDeadSymlinks(any(Node.class), anyBoolean()), never());
  }

  @Test
  public void getItemUrl() throws Exception {
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    ExtendedSession session = mock(ExtendedSession.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    Node item = mock(Node.class);
    Workspace workspace = mock(Workspace.class);
    when(session.getNodeByIdentifier("1")).thenReturn(item);
    when(item.getPath()).thenReturn("path");
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getLinkInDocumentsApplication(item.getPath())).thenReturn("/url/path");
    assertEquals("/url/path", fileDlpConnector.getItemUrl("1"));
  }

  /** Puts in quarantine a file of a space's drive, as the scan does, and returns its node in the quarantine. */
  private Node quarantineAFile() throws Exception {
    ManageableRepository repository = mock(ManageableRepository.class);
    when(repositoryService.getCurrentRepository()).thenReturn(repository);
    ExtendedSession session = mock(ExtendedSession.class);
    SessionProvider sessionProvider = mock(SessionProvider.class);
    WCM_CORE_UTILS.when(() -> WCMCoreUtils.getSystemSessionProvider()).thenReturn(sessionProvider);
    when(sessionProvider.getSession("collaboration", repository)).thenReturn(session);
    when(session.getWorkspace()).thenReturn(mock(Workspace.class));
    Node item = mock(Node.class);
    when(session.getNodeByIdentifier("1")).thenReturn(item);
    when(item.getName()).thenReturn("fileName");
    when(item.getPath()).thenReturn(QUARANTINED_FROM);
    when(item.getUUID()).thenReturn("123");
    COMMONS_UTILS.when(() -> CommonsUtils.getService(DlpPositiveItemService.class)).thenReturn(mock(DlpPositiveItemService.class));
    when(dlpOperationProcessor.getKeywords()).thenReturn("test");
    Node quarantineHome = mock(Node.class);
    Node quarantined = mock(Node.class);
    NodeIterator quarantinedNodes = mock(NodeIterator.class);
    when(session.getItem("/Quarantine")).thenReturn(quarantineHome);
    when(quarantineHome.getNodes("fileName")).thenReturn(quarantinedNodes);
    when(quarantinedNodes.hasNext()).thenReturn(true, false);
    when(quarantinedNodes.nextNode()).thenReturn(quarantined);
    SearchResult searchResult = new SearchResult("url", "title", "test", "detail", "imageUri", 1321332, 1L);
    searchResult.setExcerpts(Map.of("title", List.of("test")));

    fileDlpConnector.treatItem("1", List.of(searchResult));
    return quarantined;
  }
}
