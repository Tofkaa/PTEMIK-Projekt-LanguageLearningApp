import UiIcon from '../components/UiIcon';
/**
 * @file Friends.jsx
 * @description Main community hub component. Renders a tabbed interface allowing users
 * to manage friends, search for users, view pending requests, and track challenges.
 * Handles client-side "read receipt" logic via LocalStorage.
 */

import { Container, Row, Col, Tabs, Tab, Card, Badge } from 'react-bootstrap';
import FriendSearch from '../components/FriendSearch';
import PendingRequests from '../components/PendingRequests';
import FriendList from '../components/FriendList';
import ActiveChallenges from '../components/ActiveChallenges';
import ChallengeHistory from '../components/ChallengeHistory';
import { useNotifications } from '../context/NotificationContext';
import { useState, useEffect } from 'react';
import Leaderboard from '../components/Leaderboard';
import { useAuth } from '../context/AuthContext';
import { getScopedCounter, setScopedCounter } from '../utils/viewedStore';

/**
 * @component
 * @returns {React.ReactElement} The Community/Friends dashboard view.
 */
const Friends = () => {
    const { user } = useAuth();
    const { notifications } = useNotifications();
    const [activeTab, setActiveTab] = useState('list');

    const seenFriendsCount = getScopedCounter('seenFriendsCount', user?.userId);
    const seenHistoryCount = getScopedCounter('seenHistoryCount', user?.userId);

    const hasNewFriend = notifications.totalFriends > seenFriendsCount;
    const hasNewHistory = notifications.totalHistory > seenHistoryCount;

    const handleTabSelect = (key) => {
        setActiveTab(key);
        if (key === 'list' && notifications?.totalFriends != null) {
            setScopedCounter('seenFriendsCount', user?.userId, notifications.totalFriends);
        }
        if (key === 'history' && notifications?.totalHistory != null) {
            setScopedCounter('seenHistoryCount', user?.userId, notifications.totalHistory);
        }
    };

    useEffect(() => {
        if (activeTab === 'list' && notifications?.totalFriends != null) {
            setScopedCounter('seenFriendsCount', user?.userId, notifications.totalFriends);
        }
        if (activeTab === 'history' && notifications?.totalHistory != null) {
            setScopedCounter('seenHistoryCount', user?.userId, notifications.totalHistory);
        }
    }, [notifications?.totalFriends, notifications?.totalHistory, activeTab, user?.userId]);
    return (
        <Container className="py-5">
            <Row className="justify-content-center">
                <Col md={10} lg={8}>
                    <div className="d-flex justify-content-between align-items-center mb-4">
                        <h1 className="h2 text-light fw-bold m-0"><UiIcon name="globe" className="me-1" />Közösség</h1>
                    </div>
                    
                    <Card className="bg-dark border-secondary shadow-lg">
                        <Card.Body className="p-0">
                            <Tabs
                                id="friends-tabs"
                                aria-label="Közösségi funkciók"
                                className="border-bottom border-secondary p-3 pb-0 custom-dark-tabs"
                                activeKey={activeTab}
                                onSelect={handleTabSelect}
                            >
                                {/* FRIENDS TAB */}
                                <Tab eventKey="list" title={
                                    <span>
                                        <UiIcon name="people" className="me-1" />Barátaim
                                        {hasNewFriend && activeTab !== 'list' && (
                                            <Badge bg="info" className="ms-2">Új!</Badge> // Info színű, mert ez nem egy elvégzendő feladat
                                        )}
                                    </span>
                                }>
                                    <FriendList />
                                </Tab>
                                
                                {/* FRIENDS SEARCH TAB */}
                                <Tab eventKey="search" title={<><UiIcon name="search" className="me-1" />Keresés</>}>
                                    <div className="p-2 p-md-4">
                                        <FriendSearch /> 
                                    </div>
                                </Tab>
                                
                                {/* REQUESTS TAB */}
                                <Tab eventKey="requests" title={
                                        <span>
                                            <UiIcon name="bell" className="me-1" />Kérelmek
                                            {notifications.pendingFriends > 0 && (
                                                <Badge bg="danger" pill className="ms-2">{notifications.pendingFriends}</Badge>
                                            )}
                                        </span>
                                    }>
                                    
                                    <div className="p-4">
                                        <PendingRequests />
                                    </div>
                                </Tab>
                                
                                {/* CHALLENGES TAB */}
                                <Tab eventKey="active" title={
                                        <span>
                                            <UiIcon name="target" className="me-1" />Aktív Kihívások
                                            {notifications.pendingChallenges > 0 && (
                                                <Badge bg="danger" pill className="ms-2">{notifications.pendingChallenges}</Badge>
                                            )}
                                        </span>
                                    }>
                                  
                                    <div className="p-4">
                                        <ActiveChallenges />
                                    </div>
                                </Tab>

                                {/* HISTORY TAB */}
                                <Tab eventKey="history" title={
                                    <span>
                                        <UiIcon name="list" className="me-1" />Előzmények
                                        {hasNewHistory && activeTab !== 'history' && (
                                            <Badge bg="info" className="ms-2">Új!</Badge>
                                        )}
                                    </span>
                                }>
                                    <ChallengeHistory />
                                </Tab>
                                
                                {/* LEADERBOARD TAB */}
                                <Tab eventKey="leaderboard" title={<span><UiIcon name="trophy" className="me-1" />Ranglista</span>}>
                                    <div className="p-4">
                                        <Leaderboard defaultScope="friends" />
                                    </div>
                                </Tab>
                            </Tabs>
                        </Card.Body>
                    </Card>
                </Col>
            </Row>
        </Container>
    );
};

export default Friends;
