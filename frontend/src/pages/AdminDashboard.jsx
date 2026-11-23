import UiIcon from '../components/UiIcon';
import React from 'react';
import { Container, Row, Col, Nav, Tab } from 'react-bootstrap';
import UserManagement from '../components/admin/UserManagement';
import SystemLogs from '../components/admin/SystemLogs';
import AuditEvents from '../components/admin/AuditEvents';
import AchievementManager from '../components/admin/AchievementManager';
import ClassroomManager from '../components/admin/ClassroomManager';
import CourseManager from '../components/admin/CourseManager';
import DictionaryManager from '../components/admin/DictionaryManager';
import RewardCatalogManager from '../components/admin/RewardCatalogManager';
import UserReportManager from '../components/admin/UserReportManager';

const AdminDashboard = () => {
    return (
        <Container fluid className="py-4 text-light" style={{ minHeight: '80vh', maxWidth: '1400px' }}>
            <div className="mb-4 border-bottom border-secondary pb-3">
                <h1 className="h2 fw-bold m-0 text-danger">
                    <UiIcon name="shield" className="me-1" />
                    Adminisztrációs Központ
                </h1>
                <p className="text-secondary m-0">Rendszerfelügyelet, tartalomkezelés és moderáció</p>
            </div>

            <Tab.Container id="admin-sections" defaultActiveKey="users" mountOnEnter>
                <Row>
                    {/* OLDALSÁV (Sidebar) */}
                    <Col md={3} lg={2} className="mb-4 mb-md-0">
                        <Nav
                            variant="pills"
                            aria-label="Adminisztrációs funkciók"
                            aria-orientation="vertical"
                            className="flex-column gap-2 custom-admin-nav"
                        >
                            <Nav.Item>
                                <Nav.Link eventKey="users" className="fw-bold text-light">
                                    <UiIcon name="people" className="me-1" />
                                    Felhasználók
                                </Nav.Link>
                            </Nav.Item>
                            <Nav.Item>
                                <Nav.Link eventKey="reward-catalog" className="fw-bold text-light">
                                    <UiIcon name="diamond" className="me-1" />
                                    Profilbolt
                                </Nav.Link>
                            </Nav.Item>
                            <Nav.Item>
                                <Nav.Link eventKey="dictionary" className="fw-bold text-light">
                                    <UiIcon name="cards" className="me-1" />
                                    Szótár és SRS
                                </Nav.Link>
                            </Nav.Item>
                            <Nav.Item>
                                <Nav.Link eventKey="reports" className="fw-bold text-light">
                                    <UiIcon name="mail" className="me-1" />
                                    Bejelentések
                                </Nav.Link>
                            </Nav.Item>
                            <Nav.Item>
                                <Nav.Link eventKey="content" className="fw-bold text-light">
                                    <UiIcon name="book" className="me-1" />
                                    Tananyag CMS
                                </Nav.Link>
                            </Nav.Item>
                            <Nav.Item>
                                <Nav.Link eventKey="achievements" className="fw-bold text-light">
                                    <UiIcon name="trophy" className="me-1" />
                                    Kitüntetések
                                </Nav.Link>
                            </Nav.Item>
                            <Nav.Item>
                                <Nav.Link eventKey="classrooms" className="fw-bold text-light">
                                    <UiIcon name="school" className="me-1" />
                                    Osztálytermek
                                </Nav.Link>
                            </Nav.Item>
                            <Nav.Item>
                                <Nav.Link eventKey="logs" className="fw-bold text-light">
                                    <UiIcon name="list" className="me-1" />
                                    Rendszernapló
                                </Nav.Link>
                            </Nav.Item>
                            <Nav.Item>
                                <Nav.Link eventKey="audit" className="fw-bold text-light">
                                    <UiIcon name="search" className="me-1" />
                                    Auditesemények
                                </Nav.Link>
                            </Nav.Item>
                        </Nav>
                    </Col>

                    {/* FŐ TARTALOM (Content Area) */}
                    <Col md={9} lg={10}>
                        <Tab.Content>
                            <Tab.Pane eventKey="users">
                                <div className="p-4 border border-secondary rounded bg-dark shadow-sm">
                                    <h2 className="h4 text-info fw-bold mb-4">Felhasználók Moderációja</h2>
                                    <UserManagement />
                                </div>
                            </Tab.Pane>

                            <Tab.Pane eventKey="reward-catalog">
                                <div className="p-3 p-lg-4 border border-secondary rounded bg-dark shadow-sm">
                                    <RewardCatalogManager />
                                </div>
                            </Tab.Pane>
                            <Tab.Pane eventKey="dictionary">
                                <div className="p-4 border border-secondary rounded bg-dark shadow-sm">
                                    <h2 className="h4 text-info fw-bold mb-4">Szótár és SRS-kezelés</h2>
                                    <DictionaryManager />
                                </div>
                            </Tab.Pane>
                            <Tab.Pane eventKey="reports">
                                <div className="p-4 border border-secondary rounded bg-dark shadow-sm">
                                    <h2 className="h4 text-info fw-bold mb-4">Felhasználói bejelentések</h2>
                                    <UserReportManager />
                                </div>
                            </Tab.Pane>
                            <Tab.Pane eventKey="content">
                                <div className="p-3 p-lg-4 border border-secondary rounded bg-dark shadow-sm">
                                    <h2 className="h4 text-info fw-bold mb-4">Tananyag CMS</h2>
                                    <CourseManager />
                                </div>
                            </Tab.Pane>

                            <Tab.Pane eventKey="achievements">
                                <div className="p-4 border border-secondary rounded bg-dark shadow-sm">
                                    <h2 className="h4 text-info fw-bold mb-4">Kitüntetés Kezelő</h2>
                                    <AchievementManager />
                                </div>
                            </Tab.Pane>

                            <Tab.Pane eventKey="classrooms">
                                <div className="p-4 border border-secondary rounded bg-dark shadow-sm">
                                    <h2 className="h4 text-info fw-bold mb-4">Osztálytermek Moderációja</h2>
                                    <ClassroomManager />
                                </div>
                            </Tab.Pane>

                            <Tab.Pane eventKey="logs">
                                <div className="p-4 border border-secondary rounded bg-dark shadow-sm">
                                    <h2 className="h4 text-danger fw-bold mb-4">Rendszernapló</h2>
                                    <SystemLogs />
                                </div>
                            </Tab.Pane>
                            <Tab.Pane eventKey="audit">
                                <div className="p-4 border border-secondary rounded bg-dark shadow-sm">
                                    <h2 className="h4 text-info fw-bold mb-4">Auditesemények</h2>
                                    <AuditEvents />
                                </div>
                            </Tab.Pane>
                        </Tab.Content>
                    </Col>
                </Row>
            </Tab.Container>

            <style>{`
                .custom-admin-nav .nav-link { border-radius: 8px; transition: all 0.2s; }
                .custom-admin-nav .nav-link:hover { background-color: rgba(255,255,255,0.1); }
                .custom-admin-nav .nav-link.active { background-color: var(--bs-danger); color: white !important; box-shadow: 0 4px 6px rgba(0,0,0,0.3); }
            `}</style>
        </Container>
    );
};

export default AdminDashboard;
