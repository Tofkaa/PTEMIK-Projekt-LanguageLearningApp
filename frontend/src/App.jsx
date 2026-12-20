import { lazy } from 'react';
import Invitation from './pages/Invitation';
import EmailVerificationNotice from './components/EmailVerificationNotice';
import { AchievementFeedbackProvider } from './context/AchievementFeedbackContext';
import { BrowserRouter as Router, Routes, Route, Navigate, useLocation } from 'react-router-dom';
import { Container } from 'react-bootstrap';
import Login from './pages/Login.jsx';
import PrivateRoute from './components/PrivateRoute.jsx';
import GuestRoute from './components/GuestRoute.jsx';
import NotFound from './pages/NotFound.jsx';
import AvatarFramesProvider from './context/AvatarFramesProvider';
import NavigationBar from './components/NavigationBar.jsx';
import { AuthProvider, useAuth } from './context/AuthContext.jsx';
import { NotificationProvider } from './context/NotificationContext.jsx';
import AdminRoute from './components/AdminRoute.jsx';
import GlobalErrorToast from './components/GlobalErrorToast.jsx';
import AccessibilityFooter from './components/AccessibilityFooter.jsx';
import VerifyEmail from './components/VerifyEmail.jsx';
import VerifiedRoute from './components/VerifiedRoute.jsx';
import ForgotPassword from './pages/ForgotPassword.jsx';
import ResetPassword from './pages/ResetPassword.jsx';
import AccountDeletion from './pages/AccountDeletion.jsx';
import OAuthLinkConfirmation from './pages/OAuthLinkConfirmation.jsx';
import { ThemeProvider } from './context/ThemeContext.jsx';
import OAuth2RedirectHandler from './components/OAuth2RedirectHandler.jsx';
import Terms from './pages/Terms.jsx';
import PrivacyPolicy from './pages/PrivacyPolicy.jsx';
import AppLayout from './components/AppLayout.jsx';
import RouteContent from './components/RouteContent.jsx';

const Register = lazy(() => import('./pages/Register.jsx'));
const Dashboard = lazy(() => import('./pages/Dashboard.jsx'));
const Lesson = lazy(() => import('./pages/LessonPlayer.jsx'));
const Profile = lazy(() => import('./pages/Profile.jsx'));
const RewardShop = lazy(() => import('./pages/RewardShop.jsx'));
const OtherProfile = lazy(() => import('./pages/OtherProfile.jsx'));
const Friends = lazy(() => import('./pages/Friends.jsx'));
const ClassroomsPage = lazy(() => import('./pages/ClassroomsPage.jsx'));
const ClassroomDetail = lazy(() => import('./pages/ClassroomDetail.jsx'));
const AssignmentStart = lazy(() => import('./pages/AssignmentStart.jsx'));
const AssignmentPlayer = lazy(() => import('./pages/AssignmentPlayer.jsx'));
const AssignmentSubmissions = lazy(() => import('./pages/AssignmentSubmissions.jsx'));
const AdminDashboard = lazy(() => import('./pages/AdminDashboard.jsx'));
const VocabularyHub = lazy(() => import('./pages/VocabularyHub.jsx'));
const VocabularyPractice = lazy(() => import('./pages/VocabularyPractice.jsx'));
const FlashcardPractice = lazy(() => import('./pages/FlashcardPractice.jsx'));
const Settings = lazy(() => import('./pages/Settings.jsx'));
const UserReports = lazy(() => import('./pages/UserReports.jsx'));

const VerificationBanner = () => {
    const { user } = useAuth();
    const location = useLocation();

    if (!user) return null;

    if (user.verified === true) return null;

    // Keep the global banner out of active exercise sessions.
    const hiddenPaths = ['/assignment/session/', '/lesson/'];
    if (hiddenPaths.some(path => location.pathname.includes(path))) return null;

    return (
        <Container className="mb-3">
            <EmailVerificationNotice key={user.userId || user.email} />
        </Container>
    );
};

function App() {
    return (
        <ThemeProvider>
            <AuthProvider>
                <AvatarFramesProvider>
                    <NotificationProvider>
                        <Router>
                            <AppLayout navigation={<NavigationBar />} footer={<AccessibilityFooter />}>
                                <AchievementFeedbackProvider>
                                    <VerificationBanner />
                                    <GlobalErrorToast />
                                    <RouteContent>
                                        <Routes>
                                            <Route path="/" element={<Navigate to="/login" replace />} />

                                            <Route path="/invite/:kind" element={<Invitation />} />

                                            {/* Guest Routes */}
                                            <Route
                                                path="/login"
                                                element={
                                                    <GuestRoute>
                                                        <Login />
                                                    </GuestRoute>
                                                }
                                            />
                                            <Route
                                                path="/register"
                                                element={
                                                    <GuestRoute>
                                                        <Register />
                                                    </GuestRoute>
                                                }
                                            />
                                            <Route path="/forgot-password" element={<ForgotPassword />} />
                                            {/* Recovery is authorized by its token, including when a session already exists. */}
                                            <Route path="/reset-password" element={<ResetPassword />} />
                                            <Route path="/account-deletion" element={<AccountDeletion />} />
                                            <Route path="/terms" element={<Terms />} />
                                            <Route path="/privacy" element={<PrivacyPolicy />} />

                                            {/* Private Routes */}
                                            <Route
                                                path="/dashboard"
                                                element={
                                                    <PrivateRoute>
                                                        <Dashboard />
                                                    </PrivateRoute>
                                                }
                                            />

                                            <Route
                                                path="/oauth-link/confirm"
                                                element={
                                                    <PrivateRoute>
                                                        <OAuthLinkConfirmation />
                                                    </PrivateRoute>
                                                }
                                            />
                                            <Route
                                                path="/settings"
                                                element={
                                                    <PrivateRoute>
                                                        <Settings />
                                                    </PrivateRoute>
                                                }
                                            />
                                            <Route
                                                path="/reports"
                                                element={
                                                    <PrivateRoute>
                                                        <UserReports />
                                                    </PrivateRoute>
                                                }
                                            />

                                            {/* Classrooms pages  */}
                                            <Route
                                                path="/classrooms"
                                                element={
                                                    <VerifiedRoute>
                                                        <ClassroomsPage />
                                                    </VerifiedRoute>
                                                }
                                            />
                                            <Route
                                                path="/classrooms/:id"
                                                element={
                                                    <VerifiedRoute>
                                                        <ClassroomDetail />
                                                    </VerifiedRoute>
                                                }
                                            />

                                            {/* Assignment Engine  */}
                                            <Route
                                                path="/assignment/:id/start"
                                                element={
                                                    <VerifiedRoute>
                                                        <AssignmentStart />
                                                    </VerifiedRoute>
                                                }
                                            />
                                            <Route
                                                path="/assignment/session/:sessionId/play"
                                                element={
                                                    <VerifiedRoute>
                                                        <AssignmentPlayer />
                                                    </VerifiedRoute>
                                                }
                                            />
                                            <Route
                                                path="/assignment/:id/submissions"
                                                element={
                                                    <VerifiedRoute>
                                                        <AssignmentSubmissions />
                                                    </VerifiedRoute>
                                                }
                                            />

                                            {/* Vocabulary pages */}
                                            <Route
                                                path="/hub"
                                                element={
                                                    <PrivateRoute>
                                                        <VocabularyHub />
                                                    </PrivateRoute>
                                                }
                                            />
                                            <Route
                                                path="/vocabulary/practice"
                                                element={
                                                    <PrivateRoute>
                                                        <VocabularyPractice />
                                                    </PrivateRoute>
                                                }
                                            />
                                            <Route
                                                path="/vocabulary/flashcards"
                                                element={
                                                    <PrivateRoute>
                                                        <FlashcardPractice />
                                                    </PrivateRoute>
                                                }
                                            />

                                            <Route
                                                path="/lesson/:id"
                                                element={
                                                    <PrivateRoute>
                                                        <Lesson />
                                                    </PrivateRoute>
                                                }
                                            />
                                            <Route
                                                path="/profile"
                                                element={
                                                    <PrivateRoute>
                                                        <Profile />
                                                    </PrivateRoute>
                                                }
                                            />
                                            <Route
                                                path="/profile/shop"
                                                element={
                                                    <PrivateRoute>
                                                        <RewardShop />
                                                    </PrivateRoute>
                                                }
                                            />
                                            <Route
                                                path="/profile/:userId"
                                                element={
                                                    <VerifiedRoute>
                                                        <OtherProfile />
                                                    </VerifiedRoute>
                                                }
                                            />
                                            <Route path="/oauth2/redirect" element={<OAuth2RedirectHandler />} />

                                            <Route
                                                path="/friends"
                                                element={
                                                    <VerifiedRoute>
                                                        <Friends />
                                                    </VerifiedRoute>
                                                }
                                            />

                                            <Route path="/verify" element={<VerifyEmail />} />

                                            {/* Keep the lazy page inside the guard so ineligible sessions never request its bundle. */}
                                            <Route
                                                path="/admin"
                                                element={
                                                    <AdminRoute>
                                                        <AdminDashboard />
                                                    </AdminRoute>
                                                }
                                            />

                                            <Route path="*" element={<NotFound />} />
                                        </Routes>
                                    </RouteContent>
                                </AchievementFeedbackProvider>
                            </AppLayout>
                        </Router>
                    </NotificationProvider>
                </AvatarFramesProvider>
            </AuthProvider>
        </ThemeProvider>
    );
}

export default App;
